package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.fileformat.drako.Draco;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class GltfLoader extends GltfJsonReader {
    private static final String VARIANTS = "KHR_materials_variants";
    private static final int MAX_SKINS = 4096;
    static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            "KHR_materials_unlit", "KHR_texture_transform", "KHR_mesh_quantization",
            "EXT_mesh_gpu_instancing", "KHR_draco_mesh_compression", GltfBuffers.MESHOPT.get(0), GltfBuffers.MESHOPT.get(1),
            "KHR_texture_basisu", VARIANTS, GltfMaterialReader.CLEARCOAT, GltfMaterialReader.TRANSMISSION,
            GltfMaterialReader.VOLUME, GltfMaterialReader.IOR, GltfMaterialReader.SHEEN, GltfMaterialReader.SPECULAR,
            GltfMaterialReader.EMISSIVE_STRENGTH);
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final GltfMaterial DEFAULT_MATERIAL = new GltfMaterial(null, null, null, null, null,
            1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F,
            0.0F, 0.0F, 0.0F, GltfMaterial.AlphaMode.OPAQUE, 0.5F, false, false);

    private final JsonObject root;
    private final Set<String> requiredExtensions = new java.util.HashSet<>();
    private final GltfBuffers buffers;
    private final GltfDraco draco;
    private final Map<Integer, GltfImageData> images = new HashMap<>();
    private final Map<ResourceLocation, TextureSource> textureSources = new HashMap<>();
    private long vertexBytes;
    private final Map<Integer, float[]> zeroUvs = new HashMap<>();
    private final boolean geometryOnly;
    private final GltfTextureCatalog catalog;
    private static final Set<String> COLOR_TEXTURES = Set.of("baseColorTexture", "emissiveTexture", "sheenColorTexture", "specularColorTexture");
    private record TextureUse(ResourceLocation id, boolean color) {}
    private final List<String> lostImages = new ArrayList<>();
    private final Map<TextureUse, java.util.Optional<ResourceLocation>> resolvedTextures = new HashMap<>();
    private final List<TextureDefinition> textures;
    private final List<String> materialNames = new ArrayList<>();
    private final List<String> variants = new ArrayList<>();
    private final Map<Integer, GltfMaterial> usedMaterials = new HashMap<>();
    private final Map<GltfPrimitive, Map<Integer, GltfMaterial>> variantMappings = new HashMap<>();
    private final Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures = new HashMap<>();

    private GltfLoader(ResourceManager resourceManager, ResourceLocation location, byte[] fileBytes, GltfTextureCatalog catalog) {
        super(location);
        this.catalog = catalog;
        geometryOnly = catalog == null;
        var container = GltfContainer.parseContainer(fileBytes, location);
        this.root = JsonParser.parseString(container.json()).getAsJsonObject();
        boolean meshoptRequired = verifyAsset();
        buffers = new GltfBuffers(resourceManager, location, root, container.binaryChunk(), meshoptRequired);
        draco = new GltfDraco(location, buffers);
        this.textures = loadTextures();
        readVariantNames();
    }

    public static GltfModel load(ResourceManager resourceManager, ResourceLocation location) {
        return load(resourceManager, location, new GltfTextureCatalog());
    }

    static GltfModel loadGeometry(ResourceManager resourceManager, ResourceLocation location) {
        return load(resourceManager, location, null);
    }

    static GltfModel load(ResourceManager resourceManager, ResourceLocation location, GltfTextureCatalog catalog) {
        try {
            Resource resource = resourceManager.getResource(location)
                    .orElseThrow(() -> new GltfLoadException("Missing glTF resource " + location));
            byte[] bytes;
            try (var input = resource.open()) {
                bytes = GltfContainer.readLimited(input, location.toString());
            }
            return new GltfLoader(resourceManager, location, bytes, catalog).buildModel();
        } catch (GltfLoadException exception) {
            throw exception;
        } catch (Exception | LinkageError exception) {
            throw new GltfLoadException("Failed to load glTF model " + location + ": " + exception.getMessage(), exception);
        } catch (OutOfMemoryError exhausted) {
            throw new GltfLoadException("Not enough memory to load glTF model " + location, exhausted);
        }
    }

    private GltfModel buildModel() {
        JsonArray nodeDefinitions = array(root, "nodes");
        List<GltfNode> nodes = loadNodes(nodeDefinitions);
        int[] nodeOrder = GltfNode.parentFirstOrder(nodes);
        List<GltfSkin> skins = loadSkins(nodes);
        List<GltfScene> scenes = loadScenes(nodes);
        int defaultScene = integer(root, "scene", 0);
        if (defaultScene < 0 || defaultScene >= scenes.size()) {
            throw error("Default scene index is out of range");
        }
        List<GltfPrimitive> primitives = new ArrayList<>();
        Matrix4f[] transforms = new Matrix4f[nodes.size()];
        for (int nodeIndex : nodeOrder) {
            GltfNode node = nodes.get(nodeIndex);
            Matrix4f local = node.localTransform(null, null);
            transforms[nodeIndex] = node.parent() < 0 ? local : new Matrix4f(transforms[node.parent()]).mul(local);
        }
        record MeshKey(int mesh, int joints) {}
        Map<MeshKey, List<GltfPrimitive>> meshes = new HashMap<>();
        for (int nodeIndex = 0; nodeIndex < nodes.size(); nodeIndex++) {
            GltfNode node = nodes.get(nodeIndex);
            if (node.mesh() < 0) continue;
            int jointCount = node.skin() < 0 ? 0 : skins.get(node.skin()).joints().length;
            MeshKey key = new MeshKey(node.mesh(), jointCount);
            List<Matrix4f> instances = instanceTransforms(nodeDefinitions.get(nodeIndex).getAsJsonObject());
            List<GltfPrimitive> shared = meshes.get(key);
            if (shared == null) {
                int first = primitives.size();
                addMesh(node.mesh(), transforms[nodeIndex], primitives, nodeIndex, node.skin(), jointCount, instances);
                meshes.put(key, List.copyOf(primitives.subList(first, primitives.size())));
            } else {
                for (GltfPrimitive template : shared) {
                    primitives.add(template.forNode(transforms[nodeIndex], nodeIndex, template.skinIndex() < 0 ? -1 : node.skin(), instances));
                }
            }
        }
        GltfModel model = new GltfModel(location, primitives, embeddedTextures, nodes, scenes, defaultScene,
                loadAnimations(nodes), skins, nodeOrder, transforms,
                new GltfMaterialLibrary(materialNames, variants, usedMaterials, variantMappings));
        model.lostImages().addAll(lostImages);
        if (!geometryOnly) model.joinParts();
        return model;
    }

    private void addMesh(int meshIndex, Matrix4f transform, List<GltfPrimitive> output, int nodeIndex, int skinIndex,
                         int jointCount,
                         List<Matrix4f> instances) {
        JsonArray meshes = requiredArray(root, "meshes");
        if (meshIndex < 0 || meshIndex >= meshes.size()) {
            throw error("Mesh index " + meshIndex + " is out of range");
        }
        JsonObject mesh = meshes.get(meshIndex).getAsJsonObject();
        for (JsonElement element : requiredArray(mesh, "primitives")) {
            JsonObject primitive = element.getAsJsonObject();
            int mode = integer(primitive, "mode", 4);
            if (!drawable(mode)) {
                LOGGER.warn("Skipping a {} part of mesh {} in {}, because only triangles can be drawn",
                        mode == 0 ? "point" : "line", meshIndex, location);
                continue;
            }
            JsonObject attributes = requiredObject(primitive, "attributes");
            if (!attributes.has("POSITION")) {
                LOGGER.warn("Skipping a part of mesh {} in {}, because it has no positions", meshIndex, location);
                continue;
            }
            GltfDraco.Primitive compressed = draco.decode(primitive);
            float[] positions = draco.read(attributes, "POSITION", 3, compressed);
            int vertexCount = positions.length / 3;
            GltfBuffers.checkedArrayLength(vertexCount, 4, Float.BYTES, "Vertex colors");
            int[] indices;
            if (compressed != null) {
                indices = compressed.indices();
                if (primitive.has("indices")) {
                    var indexAccessor = buffers.accessor(requiredInt(primitive, "indices"), "index accessor");
                    if (indexAccessor.count() != indices.length) {
                        throw error("Draco index count does not match its accessor");
                    }
                }
            } else {
                int[] sourceIndices = primitive.has("indices")
                        ? buffers.readIndexAccessor(requiredInt(primitive, "indices"))
                        : sequentialIndices(vertexCount);
                indices = triangulate(sourceIndices, mode);
            }
            validateIndices(indices, vertexCount);
            GltfMaterial material = primitive.has("material")
                    ? useMaterial(requiredInt(primitive, "material")) : DEFAULT_MATERIAL;
            boolean authoredNormals = attributes.has("NORMAL");
            boolean flat = !authoredNormals && !(material.unlit() && object(primitive, "extensions").size() == 0);
            GltfVertexRemap remap = flat ? GltfVertexRemap.flat(positions, indices) : GltfVertexRemap.used(indices, vertexCount);
            if (remap.changed()) {
                buffers.reserve(remap.count(), 14, Float.BYTES, "Mesh vertices");
                positions = remap.apply(positions, 3);
                indices = remap.indices();
            }
            float[] normals = flat ? remap.normals() : authoredNormals
                    ? readVertices(attributes, "NORMAL", 3, compressed, vertexCount, remap)
                    : generateNormals(positions, indices);
            float[] textureCoordinates = attributes.has("TEXCOORD_0")
                    ? readVertices(attributes, "TEXCOORD_0", 2, compressed, vertexCount, remap)
                    : zeroUvs.computeIfAbsent(remap.count(), count -> new float[buffers.reserve(count, 2, Float.BYTES, "Texture coordinates")]);
            vertexBytes += 68L * remap.count();
            if (vertexBytes > ModMetadata.MAX_DECODED_MODEL_BYTES) {
                throw error("The vertex buffers exceed the limit of " + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB");
            }
            float[] secondaryTextureCoordinates = attributes.has("TEXCOORD_1")
                    ? readVertices(attributes, "TEXCOORD_1", 2, compressed, vertexCount, remap)
                    : textureCoordinates;
            float[][] additionalUvs = readAdditionalUvs(attributes, textureCoordinates, vertexCount, compressed, remap);
            float[] colors = attributes.has("COLOR_0")
                    ? remap.apply(readPrimitiveColors(attributes, vertexCount, compressed), 4) : null;
            float[] joints = null;
            float[] weights = null;
            boolean skinned = skinIndex >= 0 && attributes.has("JOINTS_0") && attributes.has("WEIGHTS_0");
            if (skinIndex >= 0 && !skinned) LOGGER.warn("A part of mesh {} in {} has no joints or weights, so it follows its node", meshIndex, location);
            if (skinned) {
                float[][] influences = readInfluences(attributes, vertexCount, jointCount, compressed, remap);
                joints = influences[0];
                weights = influences[1];
            }
            float[] tangents = null;
            if (authoredNormals && attributes.has("TANGENT")) {
                tangents = readVertices(attributes, "TANGENT", 4, compressed, vertexCount, remap);
                GltfTextureInfo mapped = material.normalTexture() != null ? material.normalTexture()
                        : material.extensions().clearcoat().normalTexture();
                int set = mapped == null ? 0 : mapped.textureCoordinate();
                tangents = GltfTangents.repaired(tangents, positions, normals, set == 0 ? textureCoordinates
                        : set == 1 ? secondaryTextureCoordinates
                        : additionalUvs.length > set - 2 ? additionalUvs[set - 2] : textureCoordinates, indices);
            }
            JsonArray targets = array(primitive, "targets");
            boolean morphsTangents = false;
            for (int index = 0; tangents != null && index < targets.size(); index++) {
                morphsTangents |= targets.get(index).getAsJsonObject().has("TANGENT");
            }
            if ((long) positions.length * Float.BYTES * targets.size() * (morphsTangents ? 3 : 2) > ModMetadata.MAX_DECODED_MODEL_BYTES) {
                throw error("The morph targets exceed the limit of " + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB");
            }
            float[][] morphTangents = morphsTangents ? new float[targets.size()][] : null;
            float[][] morphPositions = new float[targets.size()][];
            float[][] morphNormals = new float[targets.size()][];
            float[] still = targets.isEmpty() ? null : new float[positions.length];
            for (int targetIndex = 0; targetIndex < targets.size(); targetIndex++) {
                JsonObject target = targets.get(targetIndex).getAsJsonObject();
                if (remap.changed()) buffers.reserve(remap.count(), target.size() * 3, Float.BYTES, "Morph targets");
                morphPositions[targetIndex] = readMorph(target, "POSITION", vertexCount, remap, still);
                morphNormals[targetIndex] = authoredNormals ? readMorph(target, "NORMAL", vertexCount, remap, still) : still;
                if (morphsTangents) morphTangents[targetIndex] = readMorph(target, "TANGENT", vertexCount, remap, still);
            }
            GltfPrimitive loaded = new GltfPrimitive(positions, normals, textureCoordinates, secondaryTextureCoordinates,
                    additionalUvs, tangents, colors, joints, weights, morphPositions, morphNormals, morphTangents,
                    indices, material, transform, nodeIndex, skinned ? skinIndex : -1, instances);
            readVariantMappings(primitive, loaded);
            output.add(loaded);
        }
    }

    static boolean drawable(int mode) {
        return mode >= 4 && mode <= 6;
    }

    private float[] readVertices(JsonObject attributes, String name, int components, GltfDraco.Primitive compressed, int vertexCount,
                                 GltfVertexRemap remap) {
        float[] values = draco.read(attributes, name, components, compressed);
        requireVertexAttributeSize(name, values.length, vertexCount * components);
        return remap.apply(values, components);
    }

    private float[] readMorph(JsonObject target, String name, int vertexCount, GltfVertexRemap remap, float[] still) {
        if (!target.has(name)) return still;
        float[] values = buffers.readFloatAccessor(requiredInt(target, name), 3);
        requireVertexAttributeSize("morph " + name, values.length, vertexCount * 3);
        return remap.apply(values, 3);
    }

    private float[][] readInfluences(JsonObject attributes, int vertexCount, int jointCount, GltfDraco.Primitive compressed,
                                     GltfVertexRemap remap) {
        float[] joints = readVertices(attributes, "JOINTS_0", 4, compressed, vertexCount, remap);
        float[] weights = readVertices(attributes, "WEIGHTS_0", 4, compressed, vertexCount, remap).clone();
        int set = 1;
        for (; attributes.has("JOINTS_" + set) && attributes.has("WEIGHTS_" + set); set++) {
            if (set == 1) {
                joints = joints.clone();
                LOGGER.info("{} uses more than four joints per vertex, the strongest four are kept", location);
            }
            mergeInfluences(joints, weights, readVertices(attributes, "JOINTS_" + set, 4, compressed, vertexCount, remap),
                    readVertices(attributes, "WEIGHTS_" + set, 4, compressed, vertexCount, remap));
        }
        normalizeWeights(joints, weights, jointCount);
        return new float[][]{joints, weights};
    }

    private static void mergeInfluences(float[] joints, float[] weights, float[] moreJoints, float[] moreWeights) {
        for (int index = 0; index < weights.length; index++) {
            int first = index & ~3, weakest = first;
            for (int kept = first + 1; kept < first + 4; kept++) if (weights[kept] < weights[weakest]) weakest = kept;
            if (!(moreWeights[index] > weights[weakest])) continue;
            joints[weakest] = moreJoints[index];
            weights[weakest] = moreWeights[index];
        }
    }

    private float[][] readAdditionalUvs(JsonObject attributes, float[] fallback, int vertexCount, GltfDraco.Primitive compressed,
                                        GltfVertexRemap remap) {
        int count = 0;
        for (int set = 2; set < GltfMaterial.MAX_UV_SETS; set++) {
            if (attributes.has("TEXCOORD_" + set)) count = set - 1;
        }
        float[][] result = new float[count][];
        for (int index = 0; index < count; index++) {
            String name = "TEXCOORD_" + (index + 2);
            result[index] = attributes.has(name) ? readVertices(attributes, name, 2, compressed, vertexCount, remap) : fallback;
        }
        return result;
    }

    private float[] readPrimitiveColors(JsonObject attributes, int vertexCount, GltfDraco.Primitive compressed) {
        int accessorIndex = requiredInt(attributes, "COLOR_0");
        var accessor = buffers.accessor(accessorIndex, "COLOR_0 accessor");
        int components = buffers.componentCount(accessor.type());
        if (components != 3 && components != 4) {
            throw error("COLOR_0 must use VEC3 or VEC4");
        }
        float[] source = draco.read(attributes, "COLOR_0", components, compressed);
        return expandColors(source, components, vertexCount);
    }

    private void normalizeWeights(float[] joints, float[] weights, int jointCount) {
        for (int offset = 0; offset < weights.length; offset += 4) {
            for (int influence = 0; influence < 4; influence++) {
                int index = offset + influence;
                if (!Float.isFinite(weights[index]) || weights[index] < 0) {
                    throw error("Skin weights must be finite and nonnegative");
                }
                float joint = joints[index];
                if (joint < 0 || joint >= jointCount || joint != (int) joint) {
                    throw error("JOINTS_0 contains a joint outside its skin");
                }
            }
            float sum = weights[offset] + weights[offset + 1] + weights[offset + 2] + weights[offset + 3];
            if (!Float.isFinite(sum)) throw error("Skin weight sum is not finite");
            if (sum <= 0.0F) {
                weights[offset] = 1.0F;
                weights[offset + 1] = 0.0F;
                weights[offset + 2] = 0.0F;
                weights[offset + 3] = 0.0F;
            } else {
                weights[offset] /= sum;
                weights[offset + 1] /= sum;
                weights[offset + 2] /= sum;
                weights[offset + 3] /= sum;
            }
        }
    }

    private List<Matrix4f> instanceTransforms(JsonObject node) {
        if (!node.has("extensions")
                || !node.getAsJsonObject("extensions").has("EXT_mesh_gpu_instancing")) {
            return List.of(new Matrix4f());
        }
        JsonObject extension = node.getAsJsonObject("extensions").getAsJsonObject("EXT_mesh_gpu_instancing");
        JsonObject attributes = requiredObject(extension, "attributes");
        float[] translations = attributes.has("TRANSLATION")
                ? buffers.readFloatAccessor(requiredInt(attributes, "TRANSLATION"), 3) : null;
        float[] rotations = attributes.has("ROTATION")
                ? buffers.readFloatAccessor(requiredInt(attributes, "ROTATION"), 4) : null;
        float[] scales = attributes.has("SCALE")
                ? buffers.readFloatAccessor(requiredInt(attributes, "SCALE"), 3) : null;
        int count = translations != null ? translations.length / 3
                : rotations != null ? rotations.length / 4
                : scales != null ? scales.length / 3 : 0;
        if (count == 0) {
            throw error("EXT_mesh_gpu_instancing has no instance attributes");
        }
        if ((translations != null && translations.length / 3 != count)
                || (rotations != null && rotations.length / 4 != count)
                || (scales != null && scales.length / 3 != count)) {
            throw error("EXT_mesh_gpu_instancing attribute counts do not match");
        }
        buffers.reserve(count, 16, Float.BYTES, "Instance matrices");
        List<Matrix4f> result = new ArrayList<>(count);
        for (int index = 0; index < count; index++) {
            int offset = index * 3;
            Matrix4f matrix = new Matrix4f();
            if (translations != null) matrix.translation(translations[offset], translations[offset + 1], translations[offset + 2]);
            if (rotations != null) matrix.rotate(rotation(rotations, index * 4));
            if (scales != null) matrix.scale(scales[offset], scales[offset + 1], scales[offset + 2]);
            result.add(matrix);
        }
        return result;
    }

    private float[] expandColors(float[] source, int components, int vertexCount) {
        if (source.length != vertexCount * components) {
            throw error("COLOR_0 count does not match POSITION");
        }
        if (components == 4) {
            boolean inside = true;
            for (float value : source) inside &= value >= 0 && value <= 1;
            if (inside) return source;
            float[] result = source.clone();
            for (int index = 0; index < result.length; index++) result[index] = Math.max(0, Math.min(1, result[index]));
            return result;
        }
        float[] result = new float[vertexCount * 4];
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            int sourceOffset = vertex * components;
            int targetOffset = vertex * 4;
            for (int channel = 0; channel < 3; channel++) result[targetOffset + channel] = Math.max(0, Math.min(1, source[sourceOffset + channel]));
            result[targetOffset + 3] = 1.0F;
        }
        return result;
    }

    private GltfImageData loadImage(int index) {
        JsonArray definitions = array(root, "images");
        if (index < 0 || index >= definitions.size()) throw error("Invalid image index " + index);
        JsonObject image = definitions.get(index).getAsJsonObject();
        String mime = string(image, "mimeType", "");
        if (image.has("uri")) {
            String uri = image.get("uri").getAsString();
            byte[] bytes = buffers.source(buffers.loadUriBytes(uri));
            return new GltfImageData(bytes, isKtx2(bytes, mime)
                    || !uri.startsWith("data:") && uri.toLowerCase(Locale.ROOT).endsWith(".ktx2"));
        }
        byte[] bytes = buffers.source(buffers.viewBytes(requiredInt(image, "bufferView"), "buffer view"));
        return new GltfImageData(bytes, isKtx2(bytes, mime));
    }

    private List<TextureDefinition> loadTextures() {
        List<GltfSampler> samplers = new ArrayList<>();
        for (JsonElement element : array(root, "samplers")) {
            JsonObject sampler = element.getAsJsonObject();
            samplers.add(new GltfSampler(
                    integer(sampler, "magFilter", 9729),
                    integer(sampler, "minFilter", 9987),
                    integer(sampler, "wrapS", 10497),
                    integer(sampler, "wrapT", 10497)));
        }
        List<TextureDefinition> textures = new ArrayList<>();
        Map<TextureSource, ResourceLocation> locations = new HashMap<>();
        for (JsonElement element : array(root, "textures")) {
            JsonObject texture = element.getAsJsonObject();
            int fallbackSource = integer(texture, "source", -1);
            int source = fallbackSource;
            boolean basis = texture.has("extensions") && texture.getAsJsonObject("extensions").has("KHR_texture_basisu");
            if (basis) {
                source = requiredInt(texture.getAsJsonObject("extensions").getAsJsonObject("KHR_texture_basisu"), "source");
            }
            int samplerIndex = integer(texture, "sampler", -1);
            GltfSampler sampler = samplerIndex < 0
                    ? GltfSampler.DEFAULT
                    : indexed(samplers, samplerIndex, "sampler");
            TextureSource key = new TextureSource(source, fallbackSource == source ? -1 : fallbackSource, basis, sampler);
            ResourceLocation textureLocation = locations.computeIfAbsent(key, k -> {
                String path = "gltf_embedded/" + location.getNamespace() + "/" + location.getPath() + "/" + textures.size();
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(ModMetadata.MOD_ID, path);
                textureSources.put(id, k);
                return id;
            });
            textures.add(new TextureDefinition(textureLocation, sampler));
        }
        for (JsonElement element : array(root, "materials")) {
            JsonObject material = element.getAsJsonObject();
            materialNames.add(string(material, "name", "Material " + materialNames.size()));
        }
        return textures;
    }

    private GltfMaterial loadMaterial(int index) {
        if (index < 0 || index >= materialNames.size()) throw error("Invalid material index " + index);
        JsonObject material = root.getAsJsonArray("materials").get(index).getAsJsonObject();
        JsonObject pbr = object(material, "pbrMetallicRoughness");
        GltfTextureInfo baseColorTexture = textureInfo(pbr, "baseColorTexture", textures);
        GltfTextureInfo metallicRoughnessTexture = textureInfo(pbr, "metallicRoughnessTexture", textures);
        GltfTextureInfo normalTexture = textureInfo(material, "normalTexture", textures);
        GltfTextureInfo occlusionTexture = textureInfo(material, "occlusionTexture", textures);
        GltfTextureInfo emissiveTexture = textureInfo(material, "emissiveTexture", textures);
        float[] factor = floatArray(pbr, "baseColorFactor", new float[]{1.0F, 1.0F, 1.0F, 1.0F});
        if (factor.length != 4) {
            throw error("baseColorFactor must contain four values");
        }
        float[] emissiveFactor = floatArray(material, "emissiveFactor", new float[]{0.0F, 0.0F, 0.0F});
        if (emissiveFactor.length != 3) {
            throw error("emissiveFactor must contain three values");
        }
        if (emissiveTexture == null && material.has("emissiveTexture")) emissiveFactor = new float[3];
        GltfMaterial.AlphaMode alphaMode;
        try {
            alphaMode = GltfMaterial.AlphaMode.valueOf(string(material, "alphaMode", "OPAQUE").toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw error("Unknown material alphaMode " + material.get("alphaMode"));
        }
        boolean unlit = material.has("extensions")
                && material.getAsJsonObject("extensions").has("KHR_materials_unlit");
        return new GltfMaterial(
                baseColorTexture,
                metallicRoughnessTexture,
                normalTexture,
                occlusionTexture,
                emissiveTexture,
                factor[0], factor[1], factor[2], factor[3],
                floatValue(pbr, "metallicFactor", 1.0F),
                floatValue(pbr, "roughnessFactor", 1.0F),
                normalTexture == null ? 1.0F : floatValue(material.getAsJsonObject("normalTexture"), "scale", 1.0F),
                occlusionTexture == null ? 1.0F : floatValue(material.getAsJsonObject("occlusionTexture"), "strength", 1.0F),
                emissiveFactor[0], emissiveFactor[1], emissiveFactor[2],
                alphaMode,
                floatValue(material, "alphaCutoff", 0.5F),
                booleanValue(material, "doubleSided", false),
                unlit,
                unlit ? GltfMaterialExtensions.NONE : new GltfMaterialReader(location, materialNames.get(index),
                        requiredExtensions, this::layerTexture).read(material));
    }

    private GltfTextureInfo layerTexture(JsonObject parent, String name) {
        GltfTextureInfo info = textureInfo(parent, name, textures);
        if (info == null && parent.has(name)) throw new GltfMaterialReader.MissingImage(name);
        return info;
    }

    private GltfTextureInfo textureInfo(JsonObject parent, String name, List<TextureDefinition> textures) {
        if (!parent.has(name)) {
            return null;
        }
        JsonObject info = parent.getAsJsonObject(name);
        TextureDefinition texture = indexed(textures, requiredInt(info, "index"), "texture");
        int textureCoordinate = integer(info, "texCoord", 0);
        float[] offset = new float[]{0.0F, 0.0F};
        float[] scale = new float[]{1.0F, 1.0F};
        float rotation = 0.0F;
        if (info.has("extensions") && info.getAsJsonObject("extensions").has("KHR_texture_transform")) {
            JsonObject transform = info.getAsJsonObject("extensions").getAsJsonObject("KHR_texture_transform");
            offset = floatArray(transform, "offset", offset);
            scale = floatArray(transform, "scale", scale);
            rotation = floatValue(transform, "rotation", 0.0F);
            textureCoordinate = integer(transform, "texCoord", textureCoordinate);
        }
        if (textureCoordinate < 0 || textureCoordinate >= GltfMaterial.MAX_UV_SETS) {
            throw error(name + " uses unsupported TEXCOORD_" + textureCoordinate + "; the limit is TEXCOORD_"
                    + (GltfMaterial.MAX_UV_SETS - 1));
        }
        if (offset.length != 2 || scale.length != 2) {
            throw error(name + " has an invalid KHR_texture_transform");
        }
        ResourceLocation image = geometryOnly ? texture.location()
                : resolvedTextures.computeIfAbsent(new TextureUse(texture.location(), COLOR_TEXTURES.contains(name)), this::loadTexture).orElse(null);
        if (image == null) {
            if (!name.equals("baseColorTexture")) return null;
            image = GltfMaterial.MISSING_TEXTURE;
        }
        return new GltfTextureInfo(image, textureCoordinate, offset[0], offset[1],
                scale[0], scale[1], rotation, texture.sampler());
    }

    private GltfMaterial useMaterial(int index) {
        return usedMaterials.computeIfAbsent(index, this::loadMaterial);
    }

    private void readVariantNames() {
        JsonObject extensions = object(root, "extensions");
        if (!extensions.has(VARIANTS)) return;
        for (JsonElement item : requiredArray(requiredObject(extensions, VARIANTS), "variants")) {
            JsonObject variant = item.getAsJsonObject();
            if (!variant.has("name") || !variant.get("name").isJsonPrimitive()
                    || !variant.getAsJsonPrimitive("name").isString()) {
                throw error("Material variant requires a string name");
            }
            variants.add(requiredString(variant, "name"));
        }
        if (variants.isEmpty()) throw error("Empty material variant list");
    }

    private void readVariantMappings(JsonObject primitive, GltfPrimitive loaded) {
        if (!primitive.has("extensions")) return;
        JsonObject extensions = requiredObject(primitive, "extensions");
        if (!extensions.has(VARIANTS)) return;
        Map<Integer, GltfMaterial> result = new HashMap<>();
        for (JsonElement item : requiredArray(requiredObject(extensions, VARIANTS), "mappings")) {
            JsonObject mapping = item.getAsJsonObject();
            GltfMaterial target = useMaterial(requiredInt(mapping, "material"));
            JsonArray entries = requiredArray(mapping, "variants");
            if (entries.isEmpty()) throw error("Empty material variant mapping");
            for (JsonElement entry : entries) {
                int index = exactInt(entry, "variant");
                indexed(variants, index, "material variant");
                if (result.putIfAbsent(index, target) != null) {
                    throw error("Repeated material variant " + index + " on one primitive");
                }
            }
        }
        if (result.isEmpty()) throw error("Empty material variant mappings");
        variantMappings.put(loaded, Map.copyOf(result));
    }

    private java.util.Optional<ResourceLocation> loadTexture(TextureUse use) {
        try {
            return java.util.Optional.of(readTexture(use));
        } catch (GltfLoadException failure) {
            LOGGER.warn("Drawing {} without one of its textures: {}", location, failure.getMessage());
            lostImages.add(GltfLoadException.reason(failure.getMessage()));
            return java.util.Optional.empty();
        }
    }

    private ResourceLocation readTexture(TextureUse use) {
        TextureSource source = textureSources.get(use.id());
        GltfImageData primary;
        GltfImageData fallback = null;
        try {
            if (source.image() < 0) throw error("A texture has no image");
            primary = images.computeIfAbsent(source.image(), this::loadImage);
            if (source.basis() && !primary.ktx2()) throw error("KHR_texture_basisu source is not a KTX2 image");
        } catch (GltfLoadException failure) {
            if (source.fallback() < 0) throw failure;
            primary = images.computeIfAbsent(source.fallback(), this::loadImage);
        }
        if (source.fallback() >= 0 && primary.ktx2()) {
            try {
                fallback = images.computeIfAbsent(source.fallback(), this::loadImage);
            } catch (GltfLoadException unavailable) {
            }
        }
        ResourceLocation id = use.color() ? use.id().withSuffix("/color") : use.id();
        var shared = catalog.intern(id, new GltfEmbeddedTexture(primary, fallback, source.sampler(), use.color()));
        embeddedTextures.put(shared.location(), shared.texture());
        return shared.location();
    }

    private List<GltfNode> loadNodes(JsonArray definitions) {
        JsonArray meshDefinitions = array(root, "meshes");
        int[] parents = new int[definitions.size()];
        java.util.Arrays.fill(parents, -1);
        List<int[]> children = new ArrayList<>(definitions.size());
        for (int nodeIndex = 0; nodeIndex < definitions.size(); nodeIndex++) {
            JsonArray childDefinitions = array(definitions.get(nodeIndex).getAsJsonObject(), "children");
            int[] nodeChildren = new int[childDefinitions.size()];
            for (int childIndex = 0; childIndex < childDefinitions.size(); childIndex++) {
                int child = exactInt(childDefinitions.get(childIndex), "child");
                if (child < 0 || child >= definitions.size()) {
                    throw error("Node " + nodeIndex + " has an out-of-range child");
                }
                if (parents[child] >= 0) {
                    throw error("Node " + child + " has more than one parent");
                }
                parents[child] = nodeIndex;
                nodeChildren[childIndex] = child;
            }
            children.add(nodeChildren);
        }
        List<GltfNode> result = new ArrayList<>(definitions.size());
        for (int nodeIndex = 0; nodeIndex < definitions.size(); nodeIndex++) {
            JsonObject node = definitions.get(nodeIndex).getAsJsonObject();
            boolean hasMatrix = node.has("matrix");
            if (hasMatrix && (node.has("translation") || node.has("rotation") || node.has("scale"))) {
                throw error("Node " + nodeIndex + " defines both matrix and TRS transforms");
            }
            Matrix4f matrix = hasMatrix ? nodeTransform(node) : null;
            float[] translation = floatArray(node, "translation", new float[]{0.0F, 0.0F, 0.0F});
            float[] rotation = floatArray(node, "rotation", new float[]{0.0F, 0.0F, 0.0F, 1.0F});
            float[] scale = floatArray(node, "scale", new float[]{1.0F, 1.0F, 1.0F});
            if (translation.length != 3 || rotation.length != 4 || scale.length != 3) {
                throw error("Node " + nodeIndex + " has an invalid TRS component count");
            }
            int meshIndex = integer(node, "mesh", -1);
            if (meshIndex >= meshDefinitions.size()) {
                throw error("Node " + nodeIndex + " has an out-of-range mesh");
            }
            int morphTargetCount = meshIndex >= 0
                    ? meshMorphTargetCount(meshDefinitions.get(meshIndex).getAsJsonObject()) : 0;
            float[] weights = node.has("weights")
                    ? floatArray(node, "weights", null)
                    : meshIndex >= 0
                    ? floatArray(meshDefinitions.get(meshIndex).getAsJsonObject(), "weights", new float[morphTargetCount])
                    : new float[0];
            if (weights.length != morphTargetCount) {
                LOGGER.warn("Node {} in {} has {} morph weights for {} targets", nodeIndex, location, weights.length, morphTargetCount);
                weights = java.util.Arrays.copyOf(weights, morphTargetCount);
            }
            result.add(new GltfNode(
                    string(node, "name", "Node " + nodeIndex),
                    parents[nodeIndex],
                    children.get(nodeIndex),
                    meshIndex,
                    integer(node, "skin", -1),
                    matrix,
                    new Vector3f(translation[0], translation[1], translation[2]),
                    rotation(rotation, 0),
                    new Vector3f(scale[0], scale[1], scale[2]),
                    weights));
        }
        return result;
    }

    private int meshMorphTargetCount(JsonObject mesh) {
        int count = -1;
        for (JsonElement element : requiredArray(mesh, "primitives")) {
            if (!drawable(integer(element.getAsJsonObject(), "mode", 4))) continue;
            int primitiveCount = array(element.getAsJsonObject(), "targets").size();
            if (primitiveCount > GltfPrimitive.MAX_MORPH_TARGETS) {
                throw error("Mesh exceeds " + GltfPrimitive.MAX_MORPH_TARGETS + " morph targets per primitive");
            }
            if (count < 0) {
                count = primitiveCount;
            } else if (primitiveCount != count) {
                throw error("Mesh primitives have different morph target counts");
            }
        }
        return Math.max(count, 0);
    }

    private List<GltfScene> loadScenes(List<GltfNode> nodes) {
        JsonArray definitions = array(root, "scenes");
        List<GltfScene> result = new ArrayList<>();
        for (int sceneIndex = 0; sceneIndex < definitions.size(); sceneIndex++) {
            JsonObject scene = definitions.get(sceneIndex).getAsJsonObject();
            JsonArray roots = array(scene, "nodes");
            int[] rootIndices = new int[roots.size()];
            for (int index = 0; index < roots.size(); index++) {
                int node = exactInt(roots.get(index), "root");
                if (node < 0 || node >= nodes.size()) {
                    throw error("Scene " + sceneIndex + " has an out-of-range root node");
                }
                if (nodes.get(node).parent() >= 0) throw error("Scene root must not have a parent");
                rootIndices[index] = node;
            }
            result.add(new GltfScene(string(scene, "name", "Scene " + sceneIndex), rootIndices));
        }
        if (result.isEmpty()) {
            int[] roots = new int[(int) nodes.stream().filter(node -> node.parent() < 0).count()];
            int output = 0;
            for (int nodeIndex = 0; nodeIndex < nodes.size(); nodeIndex++) {
                if (nodes.get(nodeIndex).parent() < 0) {
                    roots[output++] = nodeIndex;
                }
            }
            result.add(new GltfScene("Default", roots));
        }
        return result;
    }

    private List<GltfAnimation> loadAnimations(List<GltfNode> nodes) {
        JsonArray definitions = array(root, "animations");
        List<GltfAnimation> result = new ArrayList<>();
        for (int animationIndex = 0; animationIndex < definitions.size(); animationIndex++) {
            JsonObject animation = definitions.get(animationIndex).getAsJsonObject();
            List<AnimationSampler> samplers = new ArrayList<>();
            for (JsonElement element : requiredArray(animation, "samplers")) {
                JsonObject sampler = element.getAsJsonObject();
                float[] times = buffers.readFloatAccessor(requiredInt(sampler, "input"), 1);
                if (times.length == 0) {
                    throw error("Animation " + animationIndex + " has an empty input accessor");
                }
                for (int key = 0; key < times.length; key++) {
                    if (!Float.isFinite(times[key]) || times[key] < 0.0F || (key > 0 && times[key] < times[key - 1])) {
                        throw error("Animation " + animationIndex + " input times are invalid");
                    }
                }
                GltfAnimation.Interpolation interpolation;
                try {
                    interpolation = GltfAnimation.Interpolation.valueOf(
                            string(sampler, "interpolation", "LINEAR").toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException exception) {
                    throw error("Animation " + animationIndex + " uses an unknown interpolation");
                }
                samplers.add(new AnimationSampler(times, requiredInt(sampler, "output"), interpolation));
            }
            List<GltfAnimation.Channel> channels = new ArrayList<>();
            var targets = new java.util.BitSet();
            float duration = 0.0F;
            int ignored = 0;
            for (JsonElement element : requiredArray(animation, "channels")) {
                JsonObject channel = element.getAsJsonObject();
                AnimationSampler sampler = indexed(samplers, requiredInt(channel, "sampler"), "animation sampler");
                duration = Math.max(duration, sampler.times()[sampler.times().length - 1]);
                JsonObject target = requiredObject(channel, "target");
                GltfAnimation.Path path = GltfAnimation.Path.find(requiredString(target, "path"));
                if (path == null || !target.has("node")) {
                    ignored++;
                    continue;
                }
                int nodeIndex = requiredInt(target, "node");
                GltfNode node = indexed(nodes, nodeIndex, "animation target node");
                int property = nodeIndex * 4 + path.ordinal();
                int components = path == GltfAnimation.Path.ROTATION ? 4
                        : path == GltfAnimation.Path.WEIGHTS ? node.weights().length : 3;
                if (targets.get(property) || node.matrix() != null || components == 0) {
                    ignored++;
                    continue;
                }
                targets.set(property);
                float[] values = path == GltfAnimation.Path.WEIGHTS
                        ? buffers.readFloatAccessor(sampler.outputAccessor(), 1)
                        : buffers.readFloatAccessor(sampler.outputAccessor(), components);
                int multiplier = sampler.interpolation() == GltfAnimation.Interpolation.CUBICSPLINE ? 3 : 1;
                if (values.length != (long) sampler.times().length * components * multiplier) {
                    throw error("Animation " + animationIndex + " output count does not match its input");
                }
                if (path == GltfAnimation.Path.ROTATION) {
                    for (int key = 0; key < sampler.times().length; key++) {
                        int start = (key * multiplier + multiplier / 2) * 4;
                        checkRotation(values, start);
                    }
                }
                channels.add(new GltfAnimation.Channel(
                        nodeIndex, path, components, sampler.interpolation(), sampler.times(), values));
            }
            String name = string(animation, "name", "Animation " + animationIndex);
            if (ignored > 0) LOGGER.warn("Ignoring {} channels of animation '{}' in {}, because they repeat another channel or cannot move their node", ignored, name, location);
            result.add(new GltfAnimation(name, duration, channels));
        }
        return result;
    }

    private List<GltfSkin> loadSkins(List<GltfNode> nodes) {
        JsonArray definitions = array(root, "skins");
        if (definitions.size() > MAX_SKINS) throw error("The model has more than " + MAX_SKINS + " skins");
        List<GltfSkin> result = new ArrayList<>();
        for (int skinIndex = 0; skinIndex < definitions.size(); skinIndex++) {
            JsonObject skin = definitions.get(skinIndex).getAsJsonObject();
            JsonArray jointDefinitions = requiredArray(skin, "joints");
            if (jointDefinitions.isEmpty() || jointDefinitions.size() > GltfSkin.MAX_JOINTS) {
                throw error("Skin " + skinIndex + " must contain between 1 and " + GltfSkin.MAX_JOINTS + " joints");
            }
            int[] joints = new int[jointDefinitions.size()];
            for (int jointIndex = 0; jointIndex < joints.length; jointIndex++) {
                int nodeIndex = exactInt(jointDefinitions.get(jointIndex), "joint");
                indexed(nodes, nodeIndex, "skin joint node");
                joints[jointIndex] = nodeIndex;
            }
            List<Matrix4f> inverseBindMatrices = new ArrayList<>(joints.length);
            if (skin.has("inverseBindMatrices")) {
                float[] values = buffers.readFloatAccessor(requiredInt(skin, "inverseBindMatrices"), 16);
                if (values.length < joints.length * 16) {
                    throw error("Skin " + skinIndex + " has fewer inverse bind matrices than joints");
                }
                for (int jointIndex = 0; jointIndex < joints.length; jointIndex++) {
                    float[] matrix = new float[16];
                    System.arraycopy(values, jointIndex * 16, matrix, 0, 16);
                    inverseBindMatrices.add(new Matrix4f().set(matrix));
                }
            } else {
                for (int jointIndex = 0; jointIndex < joints.length; jointIndex++) {
                    inverseBindMatrices.add(new Matrix4f());
                }
            }
            int skeleton = integer(skin, "skeleton", -1);
            if (skeleton >= 0) indexed(nodes, skeleton, "skin skeleton node");
            result.add(new GltfSkin(string(skin, "name", "Skin " + skinIndex), joints, inverseBindMatrices,
                    skeleton >= 0 ? skeleton : GltfNode.commonAncestor(nodes, joints)));
        }
        for (int nodeIndex = 0; nodeIndex < nodes.size(); nodeIndex++) {
            int skinIndex = nodes.get(nodeIndex).skin();
            if (skinIndex >= 0) {
                indexed(result, skinIndex, "node skin");
            }
        }
        return result;
    }

    private Matrix4f nodeTransform(JsonObject node) {
        float[] values = floatArray(node, "matrix", null);
        if (values.length != 16) {
            throw error("Node matrix must contain sixteen values");
        }
        return new Matrix4f().set(values);
    }

    private boolean isKtx2(byte[] bytes, String mimeType) {
        return "image/ktx2".equalsIgnoreCase(mimeType) || KtxImage.hasIdentifier(bytes);
    }

    private boolean verifyAsset() {
        JsonObject asset = requiredObject(root, "asset");
        String version = requiredString(asset, "version");
        if (!version.startsWith("2.")) {
            throw error("Only glTF 2.x assets are supported, found " + version);
        }
        boolean requiresMeshopt = false;
        for (JsonElement extension : array(root, "extensionsRequired")) {
            String name = extension.getAsString();
            if (!SUPPORTED_EXTENSIONS.contains(name)) {
                throw error("Required glTF extension is not supported: " + name);
            }
            requiredExtensions.add(name);
            requiresMeshopt |= GltfBuffers.MESHOPT.contains(name);
        }
        List<String> ignored = new ArrayList<>();
        for (JsonElement extension : array(root, "extensionsUsed")) {
            if (!SUPPORTED_EXTENSIONS.contains(extension.getAsString())) ignored.add(extension.getAsString());
        }
        if (!ignored.isEmpty()) LOGGER.info("{} uses optional glTF extensions without support: {}", location, ignored);
        return requiresMeshopt;
    }

    private int[] triangulate(int[] source, int mode) {
        if (mode == 4) {
            if (source.length % 3 != 0) {
                throw error("Triangle primitive index count is not divisible by three");
            }
            return source;
        }
        if (source.length < 3) {
            return new int[0];
        }
        int[] result = new int[buffers.reserve(source.length - 2, 3, Integer.BYTES, "Triangulated indices")];
        int output = 0;
        if (mode == 5) {
            for (int index = 0; index < source.length - 2; index++) {
                if ((index & 1) == 0) {
                    result[output++] = source[index];
                    result[output++] = source[index + 1];
                } else {
                    result[output++] = source[index + 1];
                    result[output++] = source[index];
                }
                result[output++] = source[index + 2];
            }
        } else {
            for (int index = 1; index < source.length - 1; index++) {
                result[output++] = source[0];
                result[output++] = source[index];
                result[output++] = source[index + 1];
            }
        }
        return result;
    }

    private float[] generateNormals(float[] positions, int[] indices) {
        float[] normals = new float[positions.length];
        Vector3f edgeA = new Vector3f();
        Vector3f edgeB = new Vector3f();
        Vector3f normal = new Vector3f();
        for (int index = 0; index < indices.length; index += 3) {
            int a = indices[index] * 3;
            int b = indices[index + 1] * 3;
            int c = indices[index + 2] * 3;
            edgeA.set(positions[b] - positions[a], positions[b + 1] - positions[a + 1], positions[b + 2] - positions[a + 2]);
            edgeB.set(positions[c] - positions[a], positions[c + 1] - positions[a + 1], positions[c + 2] - positions[a + 2]);
            edgeA.cross(edgeB, normal);
            addNormal(normals, a, normal);
            addNormal(normals, b, normal);
            addNormal(normals, c, normal);
        }
        for (int offset = 0; offset < normals.length; offset += 3) {
            normal.set(normals[offset], normals[offset + 1], normals[offset + 2]);
            if (normal.lengthSquared() > 0.0F) {
                normal.normalize();
                normals[offset] = normal.x;
                normals[offset + 1] = normal.y;
                normals[offset + 2] = normal.z;
            } else {
                normals[offset + 1] = 1.0F;
            }
        }
        return normals;
    }

    private void addNormal(float[] normals, int offset, Vector3f normal) {
        normals[offset] += normal.x;
        normals[offset + 1] += normal.y;
        normals[offset + 2] += normal.z;
    }

    private int[] sequentialIndices(int count) {
        int[] indices = new int[buffers.reserve(count, 1, Integer.BYTES, "Sequential indices")];
        for (int index = 0; index < count; index++) {
            indices[index] = index;
        }
        return indices;
    }

    private void validateIndices(int[] indices, int vertexCount) {
        for (int index : indices) {
            if (index < 0 || index >= vertexCount) {
                throw error("Primitive index " + index + " is outside its POSITION accessor");
            }
        }
    }

    private void requireVertexAttributeSize(String name, int actual, int expected) {
        if (actual != expected) {
            throw error(name + " accessor count does not match POSITION");
        }
    }

    private record TextureSource(int image, int fallback, boolean basis, GltfSampler sampler) {
    }

    private record TextureDefinition(ResourceLocation location, GltfSampler sampler) {
    }

    private record AnimationSampler(float[] times, int outputAccessor, GltfAnimation.Interpolation interpolation) {
    }

}
