package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport.Issue;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport.Severity;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static me.danialisntcool.gltfapi.api.client.GltfValidationReport.Severity.ERROR;
import static me.danialisntcool.gltfapi.api.client.GltfValidationReport.Severity.INFO;
import static me.danialisntcool.gltfapi.api.client.GltfValidationReport.Severity.WARNING;

final class GltfValidator {
    private static final int MAX_ISSUES = 200;
    private static final int MAX_REPEATS = 8;
    private static final Map<String, Integer> COMPONENTS = Map.of("SCALAR", 1, "VEC2", 2, "VEC3", 3, "VEC4", 4,
            "MAT2", 4, "MAT3", 9, "MAT4", 16);

    private record View(int buffer, long offset, long length, int stride, boolean compressed) {
    }

    private record Accessor(int componentType, String type, int count, View view, long offset, boolean sparse) {
        int components() {
            return COMPONENTS.get(type);
        }

        boolean readable() {
            return view != null && !view.compressed && !sparse;
        }
    }

    private final ResourceManager resources;
    private final ResourceLocation location;
    private final List<Issue> issues = new ArrayList<>();
    private final Map<String, Integer> repeats = new HashMap<>();
    private final List<byte[]> buffers = new ArrayList<>();
    private final List<View> views = new ArrayList<>();
    private final List<Accessor> accessors = new ArrayList<>();
    private JsonObject root = new JsonObject();
    private byte[] binary;
    private int omitted;
    private long triangles;
    private int draws;

    private final GltfTextureDecoder.Limits limits;

    private GltfValidator(ResourceManager resources, ResourceLocation location, GltfTextureDecoder.Limits limits) {
        this.resources = resources;
        this.location = location;
        this.limits = limits;
    }

    static GltfValidationReport validate(ResourceManager resources, ResourceLocation location, String gameFailure,
                                         GltfTextureDecoder.Limits limits) {
        var validator = new GltfValidator(resources, location, limits);
        boolean document = validator.read();
        if (document) validator.checkDocument();
        String failure = null;
        if (document) {
            try {
                try (GltfModel model = GltfLoader.load(resources, location)) {
                    boolean explained = validator.issues.stream().anyMatch(issue -> issue.severity() == ERROR && issue.path().startsWith("/images"));
                    if (!explained) for (String lost : model.lostImages()) validator.add(ERROR, "/images", lost, "Use smaller or fewer images.");
                }
            } catch (GltfLoadException rejected) {
                failure = GltfLoadException.reason(rejected.getMessage());
            }
        }
        boolean loads = document && failure == null && gameFailure == null;
        if (failure != null) {
            boolean explained = validator.issues.stream().anyMatch(issue -> issue.severity() == ERROR);
            validator.add(ERROR, "", "The loader stopped at: " + failure,
                    explained ? "Fix the errors above first." : "Correct this part of the file and export it again.");
        } else if (document && gameFailure != null) {
            validator.add(ERROR, "", "The file is readable, but the last load failed on the graphics card: " + GltfLoadException.reason(gameFailure),
                    "Simplify the model, or reload it if the file has changed since then.");
        }
        validator.issues.sort(java.util.Comparator.comparing(Issue::severity));
        return new GltfValidationReport(location, loads, validator.issues, validator.omitted);
    }

    private boolean read() {
        try {
            var resource = resources.getResource(location);
            if (resource.isEmpty()) {
                add(ERROR, "", "No file at assets/" + location.getNamespace() + "/" + location.getPath(),
                        "Check the namespace, the path and that the resource pack is enabled.");
                return false;
            }
            byte[] bytes;
            try (var input = resource.get().open()) {
                bytes = input.readNBytes(ModMetadata.MAX_RESOURCE_BYTES + 1);
            }
            if (bytes.length > ModMetadata.MAX_RESOURCE_BYTES) {
                add(ERROR, "", "The file is larger than the " + mebibytes(ModMetadata.MAX_RESOURCE_BYTES) + " limit",
                        "Move buffers and images to separate files, or compress the geometry.");
                return false;
            }
            var container = GltfContainer.parseContainer(bytes, location);
            binary = container.binaryChunk();
            root = JsonParser.parseString(container.json()).getAsJsonObject();
            return true;
        } catch (IOException | GltfLoadException | JsonParseException | IllegalStateException failure) {
            add(ERROR, "", "The file cannot be read: " + GltfLoadException.reason(String.valueOf(failure.getMessage())), "Export the model again as glTF 2.0 (.glb or .gltf).");
            return false;
        }
    }

    private void checkDocument() {
        section("/asset", this::asset);
        section("/extensionsUsed", this::extensions);
        section("/buffers", this::buffers);
        section("/bufferViews", this::bufferViews);
        section("/accessors", this::accessors);
        section("/images", this::images);
        section("/textures", this::textures);
        section("/materials", this::materials);
        section("/meshes", this::meshes);
        section("/nodes", this::nodes);
        section("/skins", this::skins);
        section("/scenes", this::scenes);
        section("/animations", this::animations);
        if (triangles > 200_000) add(INFO, "/meshes", String.format(Locale.ROOT, "%,d triangles in one model", triangles),
                "Offer smaller versions through GltfScreenLod for distant views.");
        if (draws > 64) add(INFO, "/meshes", draws + " separate mesh parts, each with its own draw call",
                "Join meshes that share a material.");
    }

    private void section(String path, Runnable check) {
        try {
            check.run();
        } catch (RuntimeException malformed) {
            add(ERROR, path, "Unexpected structure: " + malformed.getMessage(), "Compare this part with the glTF 2.0 specification.");
        }
    }

    private void asset() {
        JsonObject asset = object(root, "asset");
        if (asset == null || !asset.has("version")) {
            add(ERROR, "/asset/version", "The glTF version is missing", "Add \"asset\": {\"version\": \"2.0\"}.");
        } else if (!asset.get("version").getAsString().startsWith("2.")) {
            add(ERROR, "/asset/version", "glTF " + asset.get("version").getAsString() + " is not supported", "Export as glTF 2.0.");
        }
    }

    private void extensions() {
        Set<String> used = names("extensionsUsed");
        Set<String> required = names("extensionsRequired");
        int index = 0;
        for (String name : required) {
            String path = "/extensionsRequired/" + index++;
            if (!GltfLoader.SUPPORTED_EXTENSIONS.contains(name)) add(ERROR, path, name + " is required but not supported", replacement(name));
            if (!used.contains(name)) add(WARNING, path, name + " is required but missing from extensionsUsed", "List it in both arrays.");
        }
        index = 0;
        for (String name : used) {
            String path = "/extensionsUsed/" + index++;
            if (!required.contains(name) && !GltfLoader.SUPPORTED_EXTENSIONS.contains(name)) {
                add(WARNING, path, name + " is not supported and is ignored", replacement(name));
            }
        }
        undeclared(root, "", used, new HashSet<>());
    }

    private static String replacement(String name) {
        return switch (name) {
            case "KHR_materials_pbrSpecularGlossiness" -> "Convert the materials to metallic-roughness before exporting.";
            case "EXT_texture_webp", "EXT_texture_avif" -> "Save the images as PNG, JPEG or KTX2.";
            case "KHR_animation_pointer" -> "Animate node translation, rotation, scale or weights instead.";
            case "KHR_lights_punctual" -> "Remove the lights. Minecraft light levels are used instead.";
            default -> "Turn it off in the exporter if the look depends on it.";
        };
    }

    private void undeclared(JsonElement element, String path, Set<String> used, Set<String> reported) {
        if (element.isJsonArray()) {
            for (int index = 0; index < element.getAsJsonArray().size(); index++) {
                undeclared(element.getAsJsonArray().get(index), path + "/" + index, used, reported);
            }
        } else if (element.isJsonObject()) {
            for (var entry : element.getAsJsonObject().entrySet()) {
                if (entry.getKey().equals("extras")) continue;
                String child = path + "/" + entry.getKey();
                if (entry.getKey().equals("extensions") && entry.getValue().isJsonObject()) {
                    for (String name : entry.getValue().getAsJsonObject().keySet()) {
                        if (!used.contains(name) && reported.add(name)) {
                            add(WARNING, child + "/" + name, name + " is not listed in extensionsUsed", "Add it to extensionsUsed.");
                        }
                    }
                }
                undeclared(entry.getValue(), child, used, reported);
            }
        }
    }

    private void buffers() {
        JsonArray definitions = list(root, "buffers");
        for (int index = 0; index < definitions.size(); index++) {
            String path = "/buffers/" + index;
            JsonObject buffer = definitions.get(index).getAsJsonObject();
            long length = number(buffer, "byteLength", -1);
            if (length <= 0) add(ERROR, path + "/byteLength", "The buffer length must be positive", "Export the model again.");
            byte[] bytes = null;
            if (buffer.has("uri")) {
                bytes = load(buffer.get("uri").getAsString(), path + "/uri");
                if (buffer.get("uri").getAsString().startsWith("data:") && bytes != null && bytes.length > 1 << 20) {
                    add(INFO, path + "/uri", mebibytes(bytes.length) + " of embedded base64 data loads slowly and is a third larger",
                            "Export as .glb or with a separate .bin file.");
                }
            } else if (index == 0 && binary != null) {
                bytes = binary;
            } else if (!isPlaceholder(buffer)) {
                add(ERROR, path, "The buffer has no uri and no GLB binary chunk", "Export the model again as .glb or .gltf with buffers.");
            }
            if (bytes != null && bytes.length < length) {
                add(ERROR, path + "/byteLength", "The file holds " + bytes.length + " bytes but " + length + " are declared",
                        "The .bin file is truncated or belongs to another export. Copy both files together.");
            }
            buffers.add(bytes);
        }
    }

    private static boolean isPlaceholder(JsonObject buffer) {
        JsonObject extensions = object(buffer, "extensions");
        return GltfBuffers.meshopt(extensions) != null;
    }

    private byte[] load(String uri, String path) {
        try {
            if (uri.startsWith("data:")) return GltfContainer.decodeDataUri(uri, location);
            ResourceLocation target = GltfContainer.resolveRelative(uri, location);
            var resource = resources.getResource(target);
            if (resource.isEmpty()) {
                add(ERROR, path, "Missing file " + target, "Put the file next to the model, or correct the uri. Paths must be lower case.");
                return null;
            }
            try (var input = resource.get().open()) {
                byte[] bytes = input.readNBytes(ModMetadata.MAX_RESOURCE_BYTES + 1);
                if (bytes.length <= ModMetadata.MAX_RESOURCE_BYTES) return bytes;
                add(ERROR, path, target + " is larger than the " + mebibytes(ModMetadata.MAX_RESOURCE_BYTES) + " limit", "Split or compress it.");
            }
        } catch (IOException | RuntimeException failure) {
            add(ERROR, path, "Cannot read the reference: " + GltfLoadException.reason(String.valueOf(failure.getMessage())),
                    "Use a relative path with lower-case letters, digits, '_', '-', '.' and '/'.");
        }
        return null;
    }

    private void bufferViews() {
        JsonArray definitions = list(root, "bufferViews");
        JsonArray bufferDefinitions = list(root, "buffers");
        for (int index = 0; index < definitions.size(); index++) {
            String path = "/bufferViews/" + index;
            JsonObject view = definitions.get(index).getAsJsonObject();
            int buffer = reference(view, "buffer", buffers.size(), path, true);
            long offset = number(view, "byteOffset", 0), length = number(view, "byteLength", -1);
            int stride = (int) number(view, "byteStride", 0);
            JsonObject extensions = object(view, "extensions");
            boolean compressed = GltfBuffers.meshopt(extensions) != null;
            boolean valid = buffer >= 0;
            if (offset < 0 || length <= 0) {
                add(ERROR, path, "The byte range is invalid (offset " + offset + ", length " + length + ")", "Export the model again.");
                valid = false;
            } else if (valid) {
                long available = number(bufferDefinitions.get(buffer).getAsJsonObject(), "byteLength", 0);
                if (offset + length > available) {
                    add(ERROR, path + "/byteLength", "The view ends at byte " + (offset + length) + ", past buffer " + buffer
                            + " with " + available + " bytes", "The file is truncated or edited by hand. Export it again.");
                    valid = false;
                }
            }
            if (stride != 0 && (stride < 4 || stride > 252 || stride % 4 != 0)) {
                add(WARNING, path + "/byteStride", "A stride of " + stride + " is outside the glTF rules (4 to 252, multiple of 4)",
                        "Export the model again.");
            }
            views.add(valid ? new View(buffer, offset, length, stride, compressed) : null);
        }
    }

    private void accessors() {
        JsonArray definitions = list(root, "accessors");
        for (int index = 0; index < definitions.size(); index++) {
            accessors.add(accessor(definitions.get(index).getAsJsonObject(), "/accessors/" + index));
        }
    }

    private Accessor accessor(JsonObject accessor, String path) {
        int componentType = (int) number(accessor, "componentType", -1);
        String type = accessor.has("type") ? accessor.get("type").getAsString() : "";
        long count = number(accessor, "count", -1);
        int size = componentSize(componentType);
        if (size == 0) add(ERROR, path + "/componentType", "Unknown component type " + componentType, "Use 5120 to 5123, 5125 or 5126.");
        if (!COMPONENTS.containsKey(type)) add(ERROR, path + "/type", "Unknown accessor type '" + type + "'", "Use SCALAR, VEC2 to VEC4 or MAT2 to MAT4.");
        if (count < 1) add(ERROR, path + "/count", "The accessor is empty", "Remove it or export the model again.");
        int viewIndex = reference(accessor, "bufferView", views.size(), path, false);
        boolean sparse = accessor.has("sparse");
        if (size == 0 || !COMPONENTS.containsKey(type) || count < 1 || count > Integer.MAX_VALUE) return null;
        int element = size * COMPONENTS.get(type);
        if (count * COMPONENTS.get(type) * 4 > ModMetadata.MAX_DECODED_BUFFER_BYTES) {
            add(ERROR, path + "/count", "The accessor decodes to more than " + mebibytes(ModMetadata.MAX_DECODED_BUFFER_BYTES), "Split or simplify the mesh.");
            return null;
        }
        long offset = number(accessor, "byteOffset", 0);
        View view = viewIndex < 0 ? null : views.get(viewIndex);
        if (view == null) {
            if (!accessor.has("bufferView") && !sparse) add(INFO, path, "The accessor has no data and reads as zeros", "");
            return viewIndex < 0 ? new Accessor(componentType, type, (int) count, null, 0, sparse) : null;
        }
        int stride = view.stride == 0 ? element : view.stride;
        if (stride < element) {
            add(ERROR, "/bufferViews/" + viewIndex + "/byteStride", "A stride of " + stride + " is smaller than one " + element + "-byte element", "Export the model again.");
            return null;
        }
        if (offset + (count - 1) * stride + element > view.length) {
            add(ERROR, path, "The accessor reads past its buffer view " + viewIndex, "Correct count or byteOffset, or export the model again.");
            return null;
        }
        if ((view.offset + offset) % size != 0) add(WARNING, path + "/byteOffset", "The data is not aligned to " + size + " bytes", "Export the model again.");
        var result = new Accessor(componentType, type, (int) count, view, offset, sparse);
        ByteBuffer data = data(result);
        if (data != null && componentType == 5126) {
            for (int item = 0; item < count; item++) {
                for (int component = 0; component < result.components(); component++) {
                    if (Float.isFinite(data.getFloat(start(result, item) + component * 4))) continue;
                    add(ERROR, path, "Element " + item + " holds NaN or infinity", "Repair the mesh or animation in the modeling tool. Degenerate faces are a common cause.");
                    return result;
                }
            }
        }
        return result;
    }

    private ByteBuffer data(Accessor accessor) {
        if (accessor == null || !accessor.readable()) return null;
        byte[] bytes = buffers.get(accessor.view.buffer);
        return bytes == null || bytes.length < accessor.view.offset + accessor.view.length ? null
                : ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int start(Accessor accessor, int item) {
        int stride = accessor.view.stride == 0 ? componentSize(accessor.componentType) * accessor.components() : accessor.view.stride;
        return (int) (accessor.view.offset + accessor.offset + (long) item * stride);
    }

    private Set<Integer> usedImages() {
        Set<Integer> materials = new HashSet<>();
        for (JsonElement mesh : list(root, "meshes")) for (JsonElement part : list(mesh.getAsJsonObject(), "primitives")) {
            JsonObject primitive = part.getAsJsonObject();
            materials.add((int) number(primitive, "material", -1));
            JsonObject variants = object(object(primitive, "extensions"), "KHR_materials_variants");
            if (variants != null) for (JsonElement mapping : list(variants, "mappings")) {
                materials.add((int) number(mapping.getAsJsonObject(), "material", -1));
            }
        }
        Set<Integer> images = new HashSet<>();
        JsonArray definitions = list(root, "materials"), textures = list(root, "textures");
        for (int index : materials) {
            if (index < 0 || index >= definitions.size()) continue;
            for (JsonObject use : textureUses(definitions.get(index).getAsJsonObject(), "").values()) {
                int texture = (int) number(use, "index", -1);
                if (texture < 0 || texture >= textures.size()) continue;
                JsonObject definition = textures.get(texture).getAsJsonObject();
                JsonObject basis = object(object(definition, "extensions"), "KHR_texture_basisu");
                images.add((int) number(definition, "source", -1));
                if (basis != null) images.add((int) number(basis, "source", -1));
            }
        }
        return images;
    }

    private void images() {
        JsonArray definitions = list(root, "images");
        Set<Integer> used = usedImages();
        for (int index = 0; index < definitions.size(); index++) {
            if (!used.contains(index)) continue;
            String path = "/images/" + index;
            JsonObject image = definitions.get(index).getAsJsonObject();
            byte[] bytes = null;
            if (image.has("uri")) {
                bytes = load(image.get("uri").getAsString(), path + "/uri");
            } else if (image.has("bufferView")) {
                int view = reference(image, "bufferView", views.size(), path, true);
                if (view >= 0 && views.get(view) != null && buffers.get(views.get(view).buffer) != null) {
                    View range = views.get(view);
                    byte[] source = buffers.get(range.buffer);
                    if (source.length >= range.offset + range.length) {
                        bytes = java.util.Arrays.copyOfRange(source, (int) range.offset, (int) (range.offset + range.length));
                    }
                }
            } else {
                add(ERROR, path, "The image has neither uri nor bufferView", "Assign the image again and export.");
            }
            if (bytes != null) image(bytes, path);
        }
    }

    private void image(byte[] bytes, String path) {
        ByteBuffer data = ByteBuffer.wrap(bytes);
        long width = 0, height = 0;
        boolean known = true;
        if (bytes.length > 24 && data.getInt(0) == 0x89504E47) {
            width = data.getInt(16);
            height = data.getInt(20);
        } else if (KtxImage.hasIdentifier(bytes) && bytes.length > 28) {
            data.order(ByteOrder.LITTLE_ENDIAN);
            width = data.getInt(20);
            height = data.getInt(24);
        } else if (bytes.length > 12 && data.getInt(0) == 0x52494646 && data.getInt(8) == 0x57454250) {
            add(ERROR, path, "WebP images are not supported", "Save the image as PNG, JPEG or KTX2.");
            known = false;
        } else if (bytes.length < 3 || (bytes[0] & 255) != 0xFF || (bytes[1] & 255) != 0xD8) {
            add(ERROR, path, "The data is not a PNG, JPEG or KTX2 image", "Convert the image and export again.");
            known = false;
        }
        if (known) decode(bytes, path);
        if (Math.max(width, height) > 4096) {
            add(INFO, path, String.format(Locale.ROOT, "%d x %d pixels use up to %s of GPU memory uncompressed", width, height,
                    mebibytes(width * height * 16 / 3)), "Use a smaller image or KTX2 with block compression.");
        }
    }

    private void decode(byte[] bytes, String path) {
        try (var decoded = GltfTextureDecoder.decode(new GltfImageData(bytes, KtxImage.hasIdentifier(bytes)), limits)) {
            if (decoded.pixels() == null) throw new IOException("No pixels");
        } catch (IOException damaged) {
            add(ERROR, path, "The image cannot be used, so the model draws without it: " + damaged.getMessage(),
                    "Save it again as PNG, JPEG or KTX2, no larger than " + limits.maxDimension() + " pixels per edge.");
        } catch (LinkageError unavailable) {
            add(INFO, path, "The image was not decoded, because its decoder is not available here", "");
        }
    }

    private void textures() {
        JsonArray definitions = list(root, "textures");
        int images = list(root, "images").size(), samplers = list(root, "samplers").size();
        for (int index = 0; index < definitions.size(); index++) {
            String path = "/textures/" + index;
            JsonObject texture = definitions.get(index).getAsJsonObject();
            JsonObject basis = object(object(texture, "extensions"), "KHR_texture_basisu");
            boolean plain = reference(texture, "source", images, path, false) >= 0;
            boolean compressed = basis != null && reference(basis, "source", images, path + "/extensions/KHR_texture_basisu", true) >= 0;
            if (!plain && !compressed) {
                add(WARNING, path + "/source", "The texture has no usable image, so a replacement is shown", "Point source at a PNG or JPEG image, or use KHR_texture_basisu.");
            }
            reference(texture, "sampler", samplers, path, false);
        }
    }

    private void materials() {
        JsonArray definitions = list(root, "materials");
        for (int index = 0; index < definitions.size(); index++) {
            JsonObject material = definitions.get(index).getAsJsonObject();
            String path = "/materials/" + index;
            JsonObject pbr = object(material, "pbrMetallicRoughness");
            String mode = material.has("alphaMode") ? material.get("alphaMode").getAsString() : "OPAQUE";
            if (!Set.of("OPAQUE", "MASK", "BLEND").contains(mode)) {
                add(ERROR, path + "/alphaMode", "Unknown alpha mode '" + mode + "'", "Use OPAQUE, MASK or BLEND.");
            } else if (mode.equals("BLEND")) {
                add(INFO, path + "/alphaMode", "Blended surfaces are sorted on the CPU and cannot be instanced",
                        "Use MASK or OPAQUE when soft edges are not needed.");
            }
            if (pbr != null) {
                String base = path + "/pbrMetallicRoughness";
                unit(pbr, "metallicFactor", base);
                unit(pbr, "roughnessFactor", base);
                if (pbr.has("baseColorFactor")) color(pbr, "baseColorFactor", 4, base);
            }
            if (material.has("emissiveFactor")) color(material, "emissiveFactor", 3, path);
            JsonObject extensions = object(material, "extensions");
            if (extensions != null) {
                boolean unlit = extensions.has("KHR_materials_unlit");
                JsonObject transmission = object(extensions, GltfMaterialReader.TRANSMISSION);
                if (extensions.has(GltfMaterialReader.VOLUME) && (transmission == null || number(transmission, "transmissionFactor", 0) <= 0
                        && real(transmission, "transmissionFactor", 0) <= 0)) {
                    add(WARNING, path + "/extensions/" + GltfMaterialReader.VOLUME, "Volume has no effect without transmission",
                            "Set transmissionFactor above 0, or remove the volume.");
                }
                if (unlit && extensions.size() > 1) {
                    add(INFO, path + "/extensions/KHR_materials_unlit", "Unlit materials ignore their other layers", "Remove either the unlit flag or the layers.");
                }
                for (String name : List.of("clearcoatFactor", "clearcoatRoughnessFactor")) layer(extensions, GltfMaterialReader.CLEARCOAT, name, path);
                layer(extensions, GltfMaterialReader.TRANSMISSION, "transmissionFactor", path);
                layer(extensions, GltfMaterialReader.SHEEN, "sheenRoughnessFactor", path);
                layer(extensions, GltfMaterialReader.SPECULAR, "specularFactor", path);
            }
            for (var use : textureUses(material, path).entrySet()) {
                reference(use.getValue(), "index", list(root, "textures").size(), use.getKey(), true);
                int set = coordinateSet(use.getValue());
                if (set >= GltfMaterial.MAX_UV_SETS) {
                    add(ERROR, use.getKey() + "/texCoord", "TEXCOORD_" + set + " is above the limit of TEXCOORD_" + (GltfMaterial.MAX_UV_SETS - 1),
                            "Use one of the first " + GltfMaterial.MAX_UV_SETS + " UV maps.");
                }
            }
        }
    }

    private void layer(JsonObject extensions, String extension, String name, String path) {
        JsonObject layer = object(extensions, extension);
        if (layer != null) unit(layer, name, path + "/extensions/" + extension);
    }

    private void unit(JsonObject object, String name, String path) {
        float value = real(object, name, 0);
        if (!(value >= 0 && value <= 1)) {
            add(WARNING, path + "/" + name, name + " is " + value + ", outside 0 to 1", "Keep the value between 0 and 1.");
        }
    }

    private void color(JsonObject object, String name, int size, String path) {
        JsonArray values = object.getAsJsonArray(name);
        if (values.size() != size) {
            add(ERROR, path + "/" + name, name + " needs " + size + " values but has " + values.size(), "Export the material again.");
            return;
        }
        for (JsonElement value : values) {
            if (value.getAsFloat() >= 0 && value.getAsFloat() <= 1) continue;
            add(WARNING, path + "/" + name, name + " holds " + value.getAsFloat() + ", outside 0 to 1",
                    name.startsWith("emissive") ? "Use KHR_materials_emissive_strength for brighter surfaces." : "Keep the values between 0 and 1.");
            return;
        }
    }

    private Map<String, JsonObject> textureUses(JsonObject material, String path) {
        Map<String, JsonObject> uses = new java.util.LinkedHashMap<>();
        collectTextures(material, path, uses);
        return uses;
    }

    private static void collectTextures(JsonObject parent, String path, Map<String, JsonObject> uses) {
        for (var entry : parent.entrySet()) {
            if (!entry.getValue().isJsonObject() || entry.getKey().equals("extras")) continue;
            String child = path + "/" + entry.getKey();
            if (entry.getKey().endsWith("Texture")) uses.put(child, entry.getValue().getAsJsonObject());
            else collectTextures(entry.getValue().getAsJsonObject(), child, uses);
        }
    }

    private static int coordinateSet(JsonObject info) {
        JsonObject transform = object(object(info, "extensions"), "KHR_texture_transform");
        int set = (int) number(info, "texCoord", 0);
        return transform == null ? set : (int) number(transform, "texCoord", set);
    }

    private void meshes() {
        JsonArray definitions = list(root, "meshes");
        for (int index = 0; index < definitions.size(); index++) {
            JsonObject mesh = definitions.get(index).getAsJsonObject();
            JsonArray primitives = list(mesh, "primitives");
            if (primitives.isEmpty()) add(ERROR, "/meshes/" + index + "/primitives", "The mesh has no primitives", "Remove the empty mesh.");
            int targets = -1;
            for (int item = 0; item < primitives.size(); item++) {
                String path = "/meshes/" + index + "/primitives/" + item;
                JsonObject primitive = primitives.get(item).getAsJsonObject();
                draws++;
                primitive(primitive, path);
                int count = list(primitive, "targets").size();
                if (count > GltfPrimitive.MAX_MORPH_TARGETS) {
                    add(ERROR, path + "/targets", count + " morph targets exceed the limit of " + GltfPrimitive.MAX_MORPH_TARGETS, "Merge or remove shape keys.");
                }
                if (targets >= 0 && count != targets) {
                    add(ERROR, path + "/targets", "The parts of this mesh have different morph target counts", "Give every part the same shape keys.");
                }
                targets = count;
            }
        }
    }

    private void primitive(JsonObject primitive, String path) {
        int mode = (int) number(primitive, "mode", 4);
        if (!GltfLoader.drawable(mode)) {
            add(WARNING, path + "/mode", (mode == 0 ? "Points" : "Lines") + " cannot be drawn, so this part is skipped", "Convert the part to triangles or remove it.");
            return;
        }
        JsonObject attributes = object(primitive, "attributes");
        if (attributes == null || !attributes.has("POSITION")) {
            add(WARNING, path + "/attributes", "The part has no POSITION attribute and is not drawn", "Export the mesh again.");
            return;
        }
        int position = reference(attributes, "POSITION", accessors.size(), path + "/attributes", true);
        if (position < 0 || accessors.get(position) == null) return;
        int vertices = accessors.get(position).count;
        JsonObject positions = list(root, "accessors").get(position).getAsJsonObject();
        if (!positions.has("min") || !positions.has("max")) {
            add(WARNING, "/accessors/" + position, "POSITION has no min and max values", "Other tools need them. Export the model again.");
        }
        for (var entry : attributes.entrySet()) attribute(attributes, entry.getKey(), vertices, path + "/attributes");
        if (!attributes.has("NORMAL")) {
            add(INFO, path + "/attributes", "No normals, so every face is shaded flat", "Export normals for smooth surfaces.");
            if (attributes.has("TANGENT")) add(WARNING, path + "/attributes/TANGENT", "Tangents without normals are ignored", "Export normals too.");
        }
        boolean draco = object(object(primitive, "extensions"), "KHR_draco_mesh_compression") != null;
        int indexed = vertices;
        if (primitive.has("indices")) {
            int indices = reference(primitive, "indices", accessors.size(), path, true);
            if (indices >= 0 && accessors.get(indices) != null) {
                indexed = accessors.get(indices).count;
                if (!draco) indices(accessors.get(indices), indices, vertices, path + "/indices");
            }
        }
        triangles += mode == 4 ? indexed / 3 : Math.max(0, indexed - 2);
        if (mode == 4 && indexed % 3 != 0) add(ERROR, path, indexed + " indices do not form whole triangles", "Triangulate the mesh and export again.");
        surface(primitive, attributes, path);
        for (int target = 0; target < list(primitive, "targets").size(); target++) {
            JsonObject deltas = list(primitive, "targets").get(target).getAsJsonObject();
            for (String name : deltas.keySet()) attribute(deltas, name, vertices, path + "/targets/" + target);
        }
    }

    private void attribute(JsonObject attributes, String name, int vertices, String path) {
        int index = reference(attributes, name, accessors.size(), path, true);
        if (index < 0 || accessors.get(index) == null) return;
        Accessor accessor = accessors.get(index);
        if (accessor.count != vertices) {
            add(ERROR, path + "/" + name, name + " has " + accessor.count + " values for " + vertices + " vertices (accessor " + index + ")", "Export the mesh again.");
        }
        if (name.matches("JOINTS_[1-9]\\d*")) {
            add(INFO, path + "/" + name, "Only the four strongest joint influences per vertex are used", "Limit the influences to 4 in the exporter.");
        } else if (name.matches("COLOR_[1-9]\\d*")) {
            add(INFO, path + "/" + name, "Only COLOR_0 is used", "");
        } else if (name.startsWith("TEXCOORD_") && number(name.substring(9)) >= GltfMaterial.MAX_UV_SETS) {
            add(INFO, path + "/" + name, "UV maps after TEXCOORD_" + (GltfMaterial.MAX_UV_SETS - 1) + " are ignored", "");
        }
        String expected = switch (name) {
            case "POSITION", "NORMAL" -> "VEC3";
            case "JOINTS_0", "WEIGHTS_0" -> "VEC4";
            case "TANGENT" -> path.contains("/targets/") ? "VEC3" : "VEC4";
            default -> name.startsWith("TEXCOORD_") ? "VEC2" : null;
        };
        if (expected != null && !expected.equals(accessor.type)) {
            add(ERROR, path + "/" + name, name + " uses " + accessor.type + " but needs " + expected + " (accessor " + index + ")", "Export the mesh again.");
        }
    }

    private void indices(Accessor accessor, int index, int vertices, String path) {
        if (!accessor.type.equals("SCALAR") || !Set.of(5121, 5123, 5125).contains(accessor.componentType)) {
            add(ERROR, path, "Accessor " + index + " cannot hold indices", "Use SCALAR with an unsigned byte, short or int.");
            return;
        }
        ByteBuffer data = data(accessor);
        if (data == null) return;
        for (int item = 0; item < accessor.count; item++) {
            int start = start(accessor, item);
            long value = accessor.componentType == 5121 ? data.get(start) & 255
                    : accessor.componentType == 5123 ? data.getShort(start) & 65535 : Integer.toUnsignedLong(data.getInt(start));
            if (value < vertices) continue;
            add(ERROR, path, "Index " + item + " points at vertex " + value + " of " + vertices + " (accessor " + index + ")", "Export the mesh again.");
            return;
        }
    }

    private void surface(JsonObject primitive, JsonObject attributes, String path) {
        JsonArray materials = list(root, "materials");
        int index = reference(primitive, "material", materials.size(), path, false);
        if (index < 0) return;
        var uses = textureUses(materials.get(index).getAsJsonObject(), "/materials/" + index);
        boolean normalMap = false;
        Set<Integer> missing = new LinkedHashSet<>();
        for (var use : uses.entrySet()) {
            int set = coordinateSet(use.getValue());
            if (!attributes.has("TEXCOORD_" + set) && set < GltfMaterial.MAX_UV_SETS) missing.add(set);
            normalMap |= use.getKey().endsWith("ormalTexture");
        }
        for (int set : missing) {
            add(WARNING, path + "/attributes", "Material " + index + " reads TEXCOORD_" + set + ", which this part does not have",
                    "Unwrap the mesh, or point the texture at an existing UV map.");
        }
        if (normalMap && !attributes.has("TANGENT")) {
            add(INFO, path + "/attributes", "The normal map has no tangents, so they are derived from the UVs", "Export tangents if seams are visible.");
        }
    }

    private void nodes() {
        JsonArray definitions = list(root, "nodes");
        int[] parents = new int[definitions.size()];
        java.util.Arrays.fill(parents, -1);
        JsonArray meshes = list(root, "meshes");
        for (int index = 0; index < definitions.size(); index++) {
            String path = "/nodes/" + index;
            JsonObject node = definitions.get(index).getAsJsonObject();
            JsonArray children = list(node, "children");
            for (int item = 0; item < children.size(); item++) {
                int child = children.get(item).getAsInt();
                if (child < 0 || child >= parents.length) {
                    add(ERROR, path + "/children/" + item, "Node " + child + " does not exist", "Export the scene again.");
                } else if (parents[child] >= 0) {
                    add(ERROR, path + "/children/" + item, "Node " + child + " already belongs to node " + parents[child], "Give each node one parent.");
                } else {
                    parents[child] = index;
                }
            }
            if (node.has("matrix") && (node.has("translation") || node.has("rotation") || node.has("scale"))) {
                add(ERROR, path + "/matrix", "The node has both a matrix and separate transforms", "Keep only one of them.");
            }
            if (node.has("rotation")) {
                float length = 0;
                for (JsonElement value : node.getAsJsonArray("rotation")) length += value.getAsFloat() * value.getAsFloat();
                if (!(length > 0)) add(ERROR, path + "/rotation", "The rotation has no length", "Use [0, 0, 0, 1] for no rotation.");
                else if (Math.abs(length - 1) > 0.01F) add(WARNING, path + "/rotation", "The rotation is not a unit quaternion and is normalized", "Export the scene again.");
            }
            int mesh = reference(node, "mesh", meshes.size(), path, false);
            int skin = reference(node, "skin", list(root, "skins").size(), path, false);
            if (skin >= 0 && mesh >= 0) {
                JsonArray primitives = list(meshes.get(mesh).getAsJsonObject(), "primitives");
                for (int item = 0; item < primitives.size(); item++) {
                    JsonObject attributes = object(primitives.get(item).getAsJsonObject(), "attributes");
                    if (attributes != null && attributes.has("JOINTS_0") && attributes.has("WEIGHTS_0")) continue;
                    add(WARNING, "/meshes/" + mesh + "/primitives/" + item + "/attributes", "Node " + index + " skins this part, but it has no joints or weights, so it follows the node",
                            "Bind the part to the armature, or move it to a node without a skin.");
                }
            }
        }
        for (int index = 0; index < parents.length; index++) {
            int steps = 0;
            for (int current = index; current >= 0; current = parents[current]) {
                if (steps++ <= parents.length) continue;
                add(ERROR, "/nodes/" + index, "The node is its own ancestor", "Break the loop in the hierarchy.");
                return;
            }
        }
        duplicates(definitions, "/nodes", INFO, "Sockets and overrides by name find only the first node");
    }

    private void skins() {
        JsonArray definitions = list(root, "skins");
        int nodes = list(root, "nodes").size();
        for (int index = 0; index < definitions.size(); index++) {
            String path = "/skins/" + index;
            JsonObject skin = definitions.get(index).getAsJsonObject();
            JsonArray joints = list(skin, "joints");
            if (joints.isEmpty() || joints.size() > GltfSkin.MAX_JOINTS) {
                add(ERROR, path + "/joints", joints.size() + " joints. A skin needs 1 to " + GltfSkin.MAX_JOINTS, "Split the mesh or remove unused bones.");
            }
            for (int item = 0; item < joints.size(); item++) {
                int joint = joints.get(item).getAsInt();
                if (joint < 0 || joint >= nodes) add(ERROR, path + "/joints/" + item, "Node " + joint + " does not exist", "Export the armature again.");
            }
            int matrices = reference(skin, "inverseBindMatrices", accessors.size(), path, false);
            if (matrices >= 0 && accessors.get(matrices) != null
                    && (accessors.get(matrices).count < joints.size() || !accessors.get(matrices).type.equals("MAT4"))) {
                add(ERROR, path + "/inverseBindMatrices", "Accessor " + matrices + " does not hold a MAT4 for every joint", "Export the armature again.");
            }
        }
    }

    private void scenes() {
        JsonArray definitions = list(root, "scenes");
        JsonArray nodes = list(root, "nodes");
        if (nodes.isEmpty()) add(WARNING, "/nodes", "The model has no nodes, so nothing is drawn", "Place the mesh in a scene before exporting.");
        if (root.has("scene") && !definitions.isEmpty()) reference(root, "scene", definitions.size(), "", true);
        BitSet children = new BitSet();
        for (JsonElement node : nodes) for (JsonElement child : list(node.getAsJsonObject(), "children")) {
            if (child.getAsInt() >= 0) children.set(child.getAsInt());
        }
        for (int index = 0; index < definitions.size(); index++) {
            JsonArray roots = list(definitions.get(index).getAsJsonObject(), "nodes");
            for (int item = 0; item < roots.size(); item++) {
                int node = roots.get(item).getAsInt();
                String path = "/scenes/" + index + "/nodes/" + item;
                if (node < 0 || node >= nodes.size()) add(ERROR, path, "Node " + node + " does not exist", "Export the scene again.");
                else if (children.get(node)) add(ERROR, path, "Node " + node + " is a child and cannot be a scene root", "List only top-level nodes.");
            }
        }
        duplicates(definitions, "/scenes", WARNING, "Only the first scene can be selected by name");
        duplicates(list(root, "materials"), "/materials", INFO, "Overrides by name change every material with this name");
    }

    private void animations() {
        JsonArray definitions = list(root, "animations");
        JsonArray nodes = list(root, "nodes");
        for (int index = 0; index < definitions.size(); index++) {
            String path = "/animations/" + index;
            JsonObject animation = definitions.get(index).getAsJsonObject();
            JsonArray samplers = list(animation, "samplers");
            for (int item = 0; item < samplers.size(); item++) sampler(samplers.get(item).getAsJsonObject(), path + "/samplers/" + item);
            JsonArray channels = list(animation, "channels");
            Set<String> targets = new HashSet<>();
            for (int item = 0; item < channels.size(); item++) {
                JsonObject channel = channels.get(item).getAsJsonObject();
                String here = path + "/channels/" + item;
                reference(channel, "sampler", samplers.size(), here, true);
                JsonObject target = object(channel, "target");
                if (target == null || !target.has("path")) {
                    add(ERROR, here + "/target", "The channel has no target", "Remove the channel or give it a node and a path.");
                    continue;
                }
                String property = target.get("path").getAsString();
                if (!target.has("node") || GltfAnimation.Path.find(property) == null) {
                    add(WARNING, here + "/target", target.has("node") ? "'" + property + "' cannot be animated, so the channel is ignored"
                            : "The channel has no target node and is ignored", "Use translation, rotation, scale or weights of a node.");
                    continue;
                }
                int node = reference(target, "node", nodes.size(), here + "/target", true);
                if (node < 0) continue;
                if (!targets.add(node + property)) add(WARNING, here + "/target", "Another channel already animates " + property + " of node " + node + ", so this one is ignored", "Merge the two channels.");
                if (nodes.get(node).getAsJsonObject().has("matrix")) {
                    add(WARNING, here + "/target/node", "Node " + node + " uses a matrix and cannot be animated, so the channel is ignored", "Replace its matrix with translation, rotation and scale.");
                }
            }
        }
        duplicates(definitions, "/animations", WARNING, "Only the first clip can be played by name");
    }

    private void sampler(JsonObject sampler, String path) {
        String interpolation = sampler.has("interpolation") ? sampler.get("interpolation").getAsString() : "LINEAR";
        if (!Set.of("LINEAR", "STEP", "CUBICSPLINE").contains(interpolation)) {
            add(ERROR, path + "/interpolation", "Unknown interpolation '" + interpolation + "'", "Use LINEAR, STEP or CUBICSPLINE.");
        }
        int input = reference(sampler, "input", accessors.size(), path, true);
        reference(sampler, "output", accessors.size(), path, true);
        ByteBuffer data = input < 0 ? null : data(accessors.get(input));
        if (data == null || accessors.get(input).componentType != 5126) return;
        float previous = -1;
        boolean jumps = false;
        for (int key = 0; key < accessors.get(input).count; key++) {
            float time = data.getFloat(start(accessors.get(input), key));
            if (time < 0 || key > 0 && time < previous) {
                add(ERROR, path + "/input", "Key " + key + " at " + time + " s does not come after the previous key (accessor " + input + ")",
                        "Sort the keyframes and remove negative ones.");
                return;
            }
            if (key > 0 && time == previous && !jumps) {
                jumps = true;
                add(WARNING, path + "/input", "Two keys at " + time + " s make the animation jump (accessor " + input + ")", "Remove one of them, unless the jump is intended.");
            }
            previous = time;
        }
    }

    private void duplicates(JsonArray definitions, String path, Severity severity, String effect) {
        Set<String> names = new HashSet<>();
        for (int index = 0; index < definitions.size(); index++) {
            JsonObject definition = definitions.get(index).getAsJsonObject();
            if (definition.has("name") && !names.add(definition.get("name").getAsString())) {
                add(severity, path + "/" + index + "/name", "The name '" + definition.get("name").getAsString() + "' is used twice. " + effect, "Give each one its own name.");
            }
        }
    }

    private int reference(JsonObject object, String name, int size, String path, boolean required) {
        if (!object.has(name)) {
            if (required) add(ERROR, path + "/" + name, name + " is missing", "Export the model again.");
            return -1;
        }
        int index = (int) number(object, name, -1);
        if (index >= 0 && index < size) return index;
        add(ERROR, path + "/" + name, name + " points at entry " + index + ", but only " + size + " exist", "Export the model again.");
        return -1;
    }

    private Set<String> names(String field) {
        Set<String> names = new LinkedHashSet<>();
        for (JsonElement name : list(root, field)) names.add(name.getAsString());
        return names;
    }

    private static JsonArray list(JsonObject object, String name) {
        return object.has(name) ? object.getAsJsonArray(name) : new JsonArray();
    }

    private static JsonObject object(JsonObject object, String name) {
        return object != null && object.has(name) && object.get(name).isJsonObject() ? object.getAsJsonObject(name) : null;
    }

    private static long number(JsonObject object, String name, long fallback) {
        return object.has(name) ? object.get(name).getAsLong() : fallback;
    }

    private static int number(String digits) {
        try {
            return Integer.parseInt(digits);
        } catch (NumberFormatException invalid) {
            return Integer.MAX_VALUE;
        }
    }

    private static float real(JsonObject object, String name, float fallback) {
        return object.has(name) ? object.get(name).getAsFloat() : fallback;
    }

    private static int componentSize(int componentType) {
        return switch (componentType) {
            case 5120, 5121 -> 1;
            case 5122, 5123 -> 2;
            case 5125, 5126 -> 4;
            default -> 0;
        };
    }

    private static String mebibytes(long bytes) {
        return String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0);
    }

    private void add(Severity severity, String path, String message, String fix) {
        String kind = severity + message.replaceAll("[0-9]+", "#");
        if (issues.size() >= MAX_ISSUES || !path.isEmpty() && repeats.merge(kind, 1, Integer::sum) > MAX_REPEATS) omitted++;
        else issues.add(new Issue(severity, path, message, fix));
    }
}