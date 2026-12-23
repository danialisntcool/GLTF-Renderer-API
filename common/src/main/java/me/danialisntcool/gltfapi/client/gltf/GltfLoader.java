package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import dev.fileformat.drako.Draco;
import dev.fileformat.drako.DracoMesh;
import dev.fileformat.drako.DracoPointCloud;
import dev.fileformat.drako.PointAttribute;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.meshoptimizer.MeshOptimizer;
import org.slf4j.Logger;
import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class GltfLoader {
    private static final String VARIANTS = "KHR_materials_variants";
    private static final int GLB_MAGIC = 0x46546C67;
    private static final int JSON_CHUNK = 0x4E4F534A;
    private static final int BIN_CHUNK = 0x004E4942;
    static final String MESHOPT = "EXT_meshopt_compression";
    static final Set<String> SUPPORTED_EXTENSIONS = Set.of(
            "KHR_materials_unlit", "KHR_texture_transform", "KHR_mesh_quantization",
            "EXT_mesh_gpu_instancing", "KHR_draco_mesh_compression", MESHOPT,
            "KHR_texture_basisu", VARIANTS, GltfMaterialReader.CLEARCOAT, GltfMaterialReader.TRANSMISSION,
            GltfMaterialReader.VOLUME, GltfMaterialReader.IOR, GltfMaterialReader.SHEEN, GltfMaterialReader.SPECULAR,
            GltfMaterialReader.EMISSIVE_STRENGTH);
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final GltfMaterial DEFAULT_MATERIAL = new GltfMaterial(null, null, null, null, null,
            1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F, 1.0F,
            0.0F, 0.0F, 0.0F, GltfMaterial.AlphaMode.OPAQUE, 0.5F, false, false);

    private final ResourceManager resourceManager;
    private final ResourceLocation location;
    private final JsonObject root;
    private final boolean meshoptRequired;
    private final Set<String> requiredExtensions = new java.util.HashSet<>();
    private final List<BufferData> buffers;
    private final int sourceBufferCount;
    private final List<BufferView> bufferViews;
    private final List<Accessor> accessors;
    private final Map<Integer, GltfImageData> images = new HashMap<>();
    private final Map<ResourceLocation, TextureSource> textureSources = new HashMap<>();
    private long decodedBytes;
    private long sourceBytes;
    private final Map<Integer, float[]> decodedAccessors = new HashMap<>();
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
        this.catalog = catalog;
        geometryOnly = catalog == null;
        this.resourceManager = resourceManager;
        this.location = location;
        ParsedContainer container = parseContainer(fileBytes, location);
        this.root = JsonParser.parseString(container.json()).getAsJsonObject();
        meshoptRequired = verifyAsset();
        this.buffers = loadBuffers(container.binaryChunk());
        this.sourceBufferCount = buffers.size();
        this.bufferViews = loadBufferViews();
        this.accessors = loadAccessors();
        this.textures = loadTextures();
        readVariantNames();
    }

    public static GltfModel load(ResourceManager resourceManager, ResourceLocation location) {
        return load(resourceManager, location, new GltfTextureCatalog());
    }

    // Texture references keep their own ids, but no image is read.
    static GltfModel loadGeometry(ResourceManager resourceManager, ResourceLocation location) {
        return load(resourceManager, location, null);
    }
    static GltfModel load(ResourceManager resourceManager, ResourceLocation location, GltfTextureCatalog catalog) {
        try {
            Resource resource = resourceManager.getResource(location)
                    .orElseThrow(() -> new GltfLoadException("Missing glTF resource " + location));
            byte[] bytes;
            try (var input = resource.open()) {
                bytes = readLimited(input, location.toString());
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
                    primitives.add(template.forNode(transforms[nodeIndex], nodeIndex, node.skin(), instances));
                }
            }
        }
        GltfModel model = new GltfModel(location, primitives, embeddedTextures, nodes, scenes, defaultScene,
                loadAnimations(nodes), skins, nodeOrder, transforms,
                new GltfMaterialLibrary(materialNames, variants, usedMaterials, variantMappings));
        model.lostImages().addAll(lostImages);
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
            DracoPrimitiveData draco = decodeDracoPrimitive(primitive);
            JsonObject attributes = requiredObject(primitive, "attributes");
            if (!attributes.has("POSITION")) {
                throw error("Mesh primitive has no POSITION attribute");
            }
            float[] positions = readPrimitiveAttribute(attributes, "POSITION", 3, draco);
            int vertexCount = positions.length / 3;
            checkedArrayLength(vertexCount, 4, Float.BYTES, "Vertex colors");
            int[] indices;
            if (draco != null) {
                indices = draco.indices();
                if (primitive.has("indices")) {
                    Accessor indexAccessor = indexed(accessors, requiredInt(primitive, "indices"), "index accessor");
                    if (indexAccessor.count() != indices.length) {
                        throw error("Draco index count does not match its accessor");
                    }
                }
            } else {
                int[] sourceIndices = primitive.has("indices")
                        ? readIndexAccessor(requiredInt(primitive, "indices"))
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
                reserve(remap.count(), 14, Float.BYTES, "Mesh vertices");
                positions = remap.apply(positions, 3);
                indices = remap.indices();
            }
            float[] normals = flat ? remap.normals() : authoredNormals
                    ? readVertices(attributes, "NORMAL", 3, draco, vertexCount, remap)
                    : generateNormals(positions, indices);
            float[] textureCoordinates = attributes.has("TEXCOORD_0")
                    ? readVertices(attributes, "TEXCOORD_0", 2, draco, vertexCount, remap)
                    : new float[remap.count() * 2];
            float[] secondaryTextureCoordinates = attributes.has("TEXCOORD_1")
                    ? readVertices(attributes, "TEXCOORD_1", 2, draco, vertexCount, remap)
                    : textureCoordinates;
            float[][] additionalUvs = readAdditionalUvs(attributes, textureCoordinates, vertexCount, draco, remap);
            float[] colors = attributes.has("COLOR_0")
                    ? remap.apply(readPrimitiveColors(attributes, vertexCount, draco), 4) : null;
            float[] joints = null;
            float[] weights = null;
            if (skinIndex >= 0) {
                float[][] influences = readInfluences(attributes, vertexCount, jointCount, draco, remap);
                joints = influences[0];
                weights = influences[1];
            }
            float[] tangents = null;
            if (authoredNormals && attributes.has("TANGENT")) {
                tangents = readVertices(attributes, "TANGENT", 4, draco, vertexCount, remap);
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
            // Targets can share one accessor, but each needs its own space on the GPU.
            if ((long) positions.length * Float.BYTES * targets.size() * (morphsTangents ? 3 : 2) > ModMetadata.MAX_DECODED_MODEL_BYTES) {
                throw error("The morph targets exceed the limit of " + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB");
            }
            float[][] morphTangents = morphsTangents ? new float[targets.size()][] : null;
            float[][] morphPositions = new float[targets.size()][];
            float[][] morphNormals = new float[targets.size()][];
            float[] still = targets.isEmpty() ? null : new float[positions.length];
            for (int targetIndex = 0; targetIndex < targets.size(); targetIndex++) {
                JsonObject target = targets.get(targetIndex).getAsJsonObject();
                if (remap.changed()) reserve(remap.count(), target.size() * 3, Float.BYTES, "Morph targets");
                morphPositions[targetIndex] = readMorph(target, "POSITION", vertexCount, remap, still);
                morphNormals[targetIndex] = authoredNormals ? readMorph(target, "NORMAL", vertexCount, remap, still) : still;
                if (morphsTangents) morphTangents[targetIndex] = readMorph(target, "TANGENT", vertexCount, remap, still);
            }
            GltfPrimitive loaded = new GltfPrimitive(positions, normals, textureCoordinates, secondaryTextureCoordinates,
                    additionalUvs, tangents, colors, joints, weights, morphPositions, morphNormals, morphTangents,
                    indices, material, transform, nodeIndex, skinIndex, instances);
            readVariantMappings(primitive, loaded);
            output.add(loaded);
        }
    }

    static boolean drawable(int mode) {
        return mode >= 4 && mode <= 6;
    }

    private float[] readVertices(JsonObject attributes, String name, int components, DracoPrimitiveData draco, int vertexCount,
                                 GltfVertexRemap remap) {
        float[] values = readPrimitiveAttribute(attributes, name, components, draco);
        requireVertexAttributeSize(name, values.length, vertexCount * components);
        return remap.apply(values, components);
    }

    private float[] readMorph(JsonObject target, String name, int vertexCount, GltfVertexRemap remap, float[] still) {
        if (!target.has(name)) return still;
        float[] values = readFloatAccessor(requiredInt(target, name), 3);
        requireVertexAttributeSize("morph " + name, values.length, vertexCount * 3);
        return remap.apply(values, 3);
    }

    private float[][] readInfluences(JsonObject attributes, int vertexCount, int jointCount, DracoPrimitiveData draco,
                                     GltfVertexRemap remap) {
        if (!attributes.has("JOINTS_0") || !attributes.has("WEIGHTS_0")) {
            throw error("Skinned primitive is missing JOINTS_0 or WEIGHTS_0");
        }
        float[] joints = readVertices(attributes, "JOINTS_0", 4, draco, vertexCount, remap);
        float[] weights = readVertices(attributes, "WEIGHTS_0", 4, draco, vertexCount, remap).clone();
        int set = 1;
        for (; attributes.has("JOINTS_" + set) && attributes.has("WEIGHTS_" + set); set++) {
            if (set == 1) {
                joints = joints.clone();
                LOGGER.info("{} uses more than four joints per vertex, the strongest four are kept", location);
            }
            mergeInfluences(joints, weights, readVertices(attributes, "JOINTS_" + set, 4, draco, vertexCount, remap),
                    readVertices(attributes, "WEIGHTS_" + set, 4, draco, vertexCount, remap));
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

    private float[][] readAdditionalUvs(JsonObject attributes, float[] fallback, int vertexCount, DracoPrimitiveData draco,
                                        GltfVertexRemap remap) {
        int count = 0;
        for (int set = 2; set < GltfMaterial.MAX_UV_SETS; set++) {
            if (attributes.has("TEXCOORD_" + set)) count = set - 1;
        }
        float[][] result = new float[count][];
        for (int index = 0; index < count; index++) {
            String name = "TEXCOORD_" + (index + 2);
            result[index] = attributes.has(name) ? readVertices(attributes, name, 2, draco, vertexCount, remap) : fallback;
        }
        return result;
    }

    private DracoPrimitiveData decodeDracoPrimitive(JsonObject primitive) {
        if (!primitive.has("extensions")
                || !primitive.getAsJsonObject("extensions").has("KHR_draco_mesh_compression")) {
            return null;
        }
        JsonObject extension = primitive.getAsJsonObject("extensions")
                .getAsJsonObject("KHR_draco_mesh_compression");
        BufferView view = indexed(bufferViews, requiredInt(extension, "bufferView"), "Draco buffer view");
        byte[] buffer = bufferBytes(view.buffer());
        byte[] compressed = new byte[view.byteLength()];
        System.arraycopy(buffer, view.byteOffset(), compressed, 0, compressed.length);
        DracoPointCloud pointCloud;
        try {
            pointCloud = Draco.decode(compressed);
        } catch (Exception exception) {
            throw new GltfLoadException("Could not decode Draco primitive in " + location, exception);
        }
        if (!(pointCloud instanceof DracoMesh decodedMesh)) {
            throw error("Draco primitive is not a triangle mesh");
        }
        JsonObject attributeDefinitions = requiredObject(extension, "attributes");
        Map<String, Integer> attributeIds = new HashMap<>();
        for (Map.Entry<String, JsonElement> entry : attributeDefinitions.entrySet()) {
            attributeIds.put(entry.getKey(), exactInt(entry.getValue(), entry.getKey()));
        }
        int indexCount = reserve(decodedMesh.getNumFaces(), 3, Integer.BYTES, "Draco indices");
        int[] indices = new int[indexCount];
        int[] face = new int[3];
        for (int faceIndex = 0; faceIndex < decodedMesh.getNumFaces(); faceIndex++) {
            decodedMesh.readFace(faceIndex, face);
            System.arraycopy(face, 0, indices, faceIndex * 3, 3);
        }
        return new DracoPrimitiveData(decodedMesh, Map.copyOf(attributeIds), indices);
    }

    private float[] readPrimitiveAttribute(JsonObject attributes, String semantic, int components,
                                           DracoPrimitiveData draco) {
        int accessorIndex = requiredInt(attributes, semantic);
        if (draco == null || !draco.attributeIds().containsKey(semantic)) {
            return readFloatAccessor(accessorIndex, components);
        }
        Accessor accessor = indexed(accessors, accessorIndex, semantic + " accessor");
        if (componentCount(accessor.type()) != components || accessor.count() != draco.mesh().getNumPoints()) {
            throw error("Draco " + semantic + " does not match its accessor");
        }
        int uniqueId = draco.attributeIds().get(semantic);
        PointAttribute attribute = null;
        for (int attributeIndex = 0; attributeIndex < draco.mesh().getNumAttributes(); attributeIndex++) {
            PointAttribute candidate = draco.mesh().attribute(attributeIndex);
            if (Short.toUnsignedInt(candidate.getUniqueId()) == uniqueId) {
                attribute = candidate;
                break;
            }
        }
        if (attribute == null) {
            throw error("Draco attribute " + uniqueId + " for " + semantic + " is missing");
        }
        if (attribute.getComponentsCount() != components) {
            throw error("Draco " + semantic + " component count does not match its accessor");
        }
        float[] result = new float[reserve(accessor.count(), components, Float.BYTES,
                "Draco " + semantic + " accessor")];
        float[] value = new float[components];
        for (int point = 0; point < accessor.count(); point++) {
            attribute.getValue(attribute.mappedIndex(point), value);
            for (int component = 0; component < components; component++) {
                result[point * components + component] = normalizeDracoComponent(
                        value[component], accessor.componentType(), accessor.normalized());
            }
        }
        return result;
    }

    private float normalizeDracoComponent(float value, int componentType, boolean normalized) {
        if (!normalized) {
            return value;
        }
        return switch (componentType) {
            case 5120 -> Math.max(value / 127.0F, -1.0F);
            case 5121 -> value / 255.0F;
            case 5122 -> Math.max(value / 32767.0F, -1.0F);
            case 5123 -> value / 65535.0F;
            case 5125 -> (float) (value / 4294967295.0);
            case 5126 -> value;
            default -> throw error("Unsupported Draco accessor component type " + componentType);
        };
    }

    private float[] readPrimitiveColors(JsonObject attributes, int vertexCount, DracoPrimitiveData draco) {
        int accessorIndex = requiredInt(attributes, "COLOR_0");
        Accessor accessor = indexed(accessors, accessorIndex, "COLOR_0 accessor");
        int components = componentCount(accessor.type());
        if (components != 3 && components != 4) {
            throw error("COLOR_0 must use VEC3 or VEC4");
        }
        float[] source = readPrimitiveAttribute(attributes, "COLOR_0", components, draco);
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
                ? readFloatAccessor(requiredInt(attributes, "TRANSLATION"), 3) : null;
        float[] rotations = attributes.has("ROTATION")
                ? readFloatAccessor(requiredInt(attributes, "ROTATION"), 4) : null;
        float[] scales = attributes.has("SCALE")
                ? readFloatAccessor(requiredInt(attributes, "SCALE"), 3) : null;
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
        reserve(count, 16, Float.BYTES, "Instance matrices");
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
            return source;
        }
        float[] result = new float[vertexCount * 4];
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            int sourceOffset = vertex * components;
            int targetOffset = vertex * 4;
            result[targetOffset] = source[sourceOffset];
            result[targetOffset + 1] = source[sourceOffset + 1];
            result[targetOffset + 2] = source[sourceOffset + 2];
            result[targetOffset + 3] = 1.0F;
        }
        return result;
    }

    // Several parts often read the same accessor. Callers must not change the result.
    private float[] readFloatAccessor(int accessorIndex, int expectedComponents) {
        float[] known = decodedAccessors.get(accessorIndex);
        if (known == null) {
            known = decodeFloatAccessor(accessorIndex, expectedComponents);
            decodedAccessors.put(accessorIndex, known);
        } else if (componentCount(accessors.get(accessorIndex).type()) != expectedComponents) {
            throw error("Accessor " + accessorIndex + " is used with different component counts");
        }
        return known;
    }

    private float[] decodeFloatAccessor(int accessorIndex, int expectedComponents) {
        Accessor accessor = indexed(accessors, accessorIndex, "accessor");
        int components = componentCount(accessor.type());
        if (components != expectedComponents) {
            throw error("Accessor " + accessorIndex + " uses " + accessor.type() + " but expected " + expectedComponents + " components");
        }
        int length = reserve(accessor.count(), components, Float.BYTES, "Accessor " + accessorIndex);
        float[] result;
        int componentSize = componentSize(accessor.componentType());
        int elementSize = componentSize * components;
        if (accessor.bufferView() >= 0) {
            BufferView view = indexed(bufferViews, accessor.bufferView(), "buffer view");
            byte[] buffer = bufferBytes(view.buffer());
            int stride = view.byteStride() == 0 ? elementSize : view.byteStride();
            validateReadRange(buffer, view, accessor.byteOffset(), accessor.count(), stride, elementSize);
            result = new float[length];
            ByteBuffer data = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN);
            int start = view.byteOffset() + accessor.byteOffset();
            if (accessor.componentType() == 5126 && stride == elementSize) {
                data.position(start).asFloatBuffer().get(result);
                for (float value : result) finite(value, "accessor");
            } else {
                for (int element = 0; element < accessor.count(); element++) {
                    int offset = start + element * stride;
                    for (int component = 0; component < components; component++) {
                        result[element * components + component] = readComponentAsFloat(
                                data, offset + component * componentSize, accessor.componentType(), accessor.normalized());
                    }
                }
            }
        } else {
            result = new float[length];
        }
        applySparseFloats(accessorIndex, accessor, result, components);
        return result;
    }

    private int[] readIndexAccessor(int accessorIndex) {
        Accessor accessor = indexed(accessors, accessorIndex, "accessor");
        if (!"SCALAR".equals(accessor.type())) {
            throw error("Index accessor " + accessorIndex + " must use SCALAR");
        }
        if (accessor.componentType() != 5121 && accessor.componentType() != 5123 && accessor.componentType() != 5125) {
            throw error("Index accessor " + accessorIndex + " must use unsigned byte, unsigned short, or unsigned int");
        }
        int length = reserve(accessor.count(), 1, Integer.BYTES, "Index accessor " + accessorIndex);
        int[] result;
        int componentSize = componentSize(accessor.componentType());
        if (accessor.bufferView() >= 0) {
            BufferView view = indexed(bufferViews, accessor.bufferView(), "buffer view");
            byte[] buffer = bufferBytes(view.buffer());
            int stride = view.byteStride() == 0 ? componentSize : view.byteStride();
            validateReadRange(buffer, view, accessor.byteOffset(), accessor.count(), stride, componentSize);
            result = new int[length];
            ByteBuffer data = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN);
            int start = view.byteOffset() + accessor.byteOffset();
            for (int index = 0; index < result.length; index++) {
                result[index] = readUnsignedInt(data, start + index * stride, accessor.componentType(), "index");
            }
        } else {
            result = new int[length];
        }
        applySparseIndices(accessorIndex, accessor, result);
        return result;
    }

    private void applySparseFloats(int accessorIndex, Accessor accessor, float[] result, int components) {
        SparseAccessor sparse = accessor.sparse();
        if (sparse == null) {
            return;
        }
        int[] targetIndices = readSparseTargetIndices(accessorIndex, accessor.count(), sparse);
        BufferView valuesView = indexed(bufferViews, sparse.valuesBufferView(), "sparse values buffer view");
        byte[] valuesBuffer = bufferBytes(valuesView.buffer());
        int componentSize = componentSize(accessor.componentType());
        int elementSize = componentSize * components;
        validateReadRange(valuesBuffer, valuesView, sparse.valuesByteOffset(), sparse.count(), elementSize, elementSize);
        ByteBuffer data = ByteBuffer.wrap(valuesBuffer).order(ByteOrder.LITTLE_ENDIAN);
        int start = valuesView.byteOffset() + sparse.valuesByteOffset();
        for (int sparseIndex = 0; sparseIndex < sparse.count(); sparseIndex++) {
            int targetOffset = targetIndices[sparseIndex] * components;
            int sourceOffset = start + sparseIndex * elementSize;
            for (int component = 0; component < components; component++) {
                result[targetOffset + component] = readComponentAsFloat(
                        data, sourceOffset + component * componentSize, accessor.componentType(), accessor.normalized());
            }
        }
    }

    private void applySparseIndices(int accessorIndex, Accessor accessor, int[] result) {
        SparseAccessor sparse = accessor.sparse();
        if (sparse == null) {
            return;
        }
        int[] targetIndices = readSparseTargetIndices(accessorIndex, accessor.count(), sparse);
        BufferView valuesView = indexed(bufferViews, sparse.valuesBufferView(), "sparse values buffer view");
        byte[] valuesBuffer = bufferBytes(valuesView.buffer());
        int componentSize = componentSize(accessor.componentType());
        validateReadRange(valuesBuffer, valuesView, sparse.valuesByteOffset(), sparse.count(), componentSize, componentSize);
        ByteBuffer data = ByteBuffer.wrap(valuesBuffer).order(ByteOrder.LITTLE_ENDIAN);
        int start = valuesView.byteOffset() + sparse.valuesByteOffset();
        for (int sparseIndex = 0; sparseIndex < sparse.count(); sparseIndex++) {
            result[targetIndices[sparseIndex]] = readUnsignedInt(
                    data, start + sparseIndex * componentSize, accessor.componentType(), "sparse index value");
        }
    }

    private int[] readSparseTargetIndices(int accessorIndex, int accessorCount, SparseAccessor sparse) {
        if (sparse.count() < 0 || sparse.count() > accessorCount) {
            throw error("Sparse accessor " + accessorIndex + " has an invalid count");
        }
        if (sparse.indicesComponentType() != 5121 && sparse.indicesComponentType() != 5123
                && sparse.indicesComponentType() != 5125) {
            throw error("Sparse accessor " + accessorIndex + " uses an invalid index component type");
        }
        BufferView view = indexed(bufferViews, sparse.indicesBufferView(), "sparse indices buffer view");
        byte[] buffer = bufferBytes(view.buffer());
        int componentSize = componentSize(sparse.indicesComponentType());
        validateReadRange(buffer, view, sparse.indicesByteOffset(), sparse.count(), componentSize, componentSize);
        ByteBuffer data = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN);
        int[] result = new int[sparse.count()];
        int start = view.byteOffset() + sparse.indicesByteOffset();
        int previous = -1;
        for (int index = 0; index < result.length; index++) {
            int value = readUnsignedInt(data, start + index * componentSize, sparse.indicesComponentType(), "sparse target index");
            if (value >= accessorCount || value <= previous) {
                throw error("Sparse accessor " + accessorIndex + " has out-of-range or unsorted indices");
            }
            result[index] = value;
            previous = value;
        }
        return result;
    }

    private int readUnsignedInt(ByteBuffer data, int offset, int componentType, String label) {
        long value = switch (componentType) {
            case 5121 -> Byte.toUnsignedInt(data.get(offset));
            case 5123 -> Short.toUnsignedInt(data.getShort(offset));
            case 5125 -> Integer.toUnsignedLong(data.getInt(offset));
            default -> throw error("Invalid unsigned component type for " + label);
        };
        if (value > Integer.MAX_VALUE) {
            throw error(label + " exceeds Minecraft's supported vertex range");
        }
        return (int) value;
    }

    private List<BufferData> loadBuffers(byte[] binaryChunk) {
        JsonArray definitions = array(root, "buffers");
        List<BufferData> result = new ArrayList<>(definitions.size());
        for (int index = 0; index < definitions.size(); index++) {
            JsonObject definition = definitions.get(index).getAsJsonObject();
            int declaredLength = requiredInt(definition, "byteLength");
            if (declaredLength <= 0) {
                throw error("Buffer " + index + " must have a positive byteLength");
            }
            byte[] data;
            if (definition.has("uri")) {
                data = source(loadUriBytes(definition.get("uri").getAsString()));
            } else if (index == 0 && binaryChunk != null) {
                data = binaryChunk;
            } else if (meshoptRequired) {
                data = null;
            } else {
                throw error("Buffer " + index + " has no URI or GLB binary chunk");
            }
            if (data != null && data.length < declaredLength) {
                throw error("Buffer " + index + " is shorter than its declared byteLength");
            }
            result.add(new BufferData(data, declaredLength));
        }
        return result;
    }

    private List<BufferView> loadBufferViews() {
        List<BufferView> result = new ArrayList<>();
        for (JsonElement element : array(root, "bufferViews")) {
            JsonObject view = element.getAsJsonObject();
            BufferView fallback = new BufferView(requiredInt(view, "buffer"), integer(view, "byteOffset", 0),
                    requiredInt(view, "byteLength"), integer(view, "byteStride", 0));
            BufferData source = sourceBuffer(fallback.buffer());
            if (fallback.byteOffset() < 0 || fallback.byteLength() <= 0 || fallback.byteStride() < 0
                    || (long) fallback.byteOffset() + fallback.byteLength() > source.length()) {
                throw error("Buffer view is outside its declared buffer");
            }
            JsonObject extensions = view.getAsJsonObject("extensions");
            JsonObject compression = extensions == null ? null : extensions.getAsJsonObject(MESHOPT);
            if (compression != null) {
                try {
                    result.add(decodeMeshoptBufferView(fallback, compression));
                    continue;
                } catch (GltfLoadException | LinkageError exception) {
                    if (meshoptRequired || source.bytes() == null) {
                        throw exception;
                    }
                }
            }
            bufferBytes(fallback.buffer());
            result.add(fallback);
        }
        return result;
    }

    private BufferView decodeMeshoptBufferView(BufferView parent, JsonObject extension) {
        int sourceBufferIndex = requiredInt(extension, "buffer");
        BufferData sourceBuffer = sourceBuffer(sourceBufferIndex);
        byte[] sourceBytes = bufferBytes(sourceBufferIndex);
        int sourceOffset = integer(extension, "byteOffset", 0);
        int sourceLength = requiredInt(extension, "byteLength");
        int stride = requiredInt(extension, "byteStride");
        int count = requiredInt(extension, "count");
        if (sourceOffset < 0 || sourceLength <= 0 || stride <= 0 || count <= 0
                || (long) sourceOffset + sourceLength > sourceBuffer.length()
                || (long) stride * count > ModMetadata.MAX_DECODED_BUFFER_BYTES) {
            throw error("EXT_meshopt_compression contains an invalid byte range");
        }
        int outputLength = stride * count;
        if (parent.byteLength() != outputLength || parent.byteStride() != 0 && parent.byteStride() != stride) {
            throw error("EXT_meshopt_compression output size does not match its buffer view");
        }
        String mode = requiredString(extension, "mode");
        String filter = string(extension, "filter", "NONE");
        boolean validMode = switch (mode) {
            case "ATTRIBUTES" -> stride % 4 == 0 && stride <= 256;
            case "TRIANGLES" -> (stride == 2 || stride == 4) && count % 3 == 0;
            case "INDICES" -> stride == 2 || stride == 4;
            default -> false;
        };
        boolean validFilter = switch (filter) {
            case "NONE" -> true;
            case "OCTAHEDRAL" -> "ATTRIBUTES".equals(mode) && (stride == 4 || stride == 8);
            case "QUATERNION" -> "ATTRIBUTES".equals(mode) && stride == 8;
            case "EXPONENTIAL" -> "ATTRIBUTES".equals(mode) && stride % 4 == 0;
            default -> false;
        };
        if (!validMode || !validFilter) {
            throw error("EXT_meshopt_compression has an invalid mode, filter or stride");
        }
        countSource(outputLength);
        ByteBuffer source = MemoryUtil.memAlloc(sourceLength);
        ByteBuffer output = null;
        try {
            output = MemoryUtil.memAlloc(outputLength);
            source.put(sourceBytes, sourceOffset, sourceLength).flip();
            int status = switch (mode) {
                case "ATTRIBUTES" -> MeshOptimizer.meshopt_decodeVertexBuffer(output, count, stride, source);
                case "TRIANGLES" -> MeshOptimizer.meshopt_decodeIndexBuffer(output, count, stride, source);
                case "INDICES" -> MeshOptimizer.meshopt_decodeIndexSequence(output, count, stride, source);
                default -> throw error("Unknown EXT_meshopt_compression mode " + mode);
            };
            if (status != 0) {
                throw error("Meshoptimizer rejected compressed buffer data with status " + status);
            }
            switch (filter) {
                case "NONE" -> {
                }
                case "OCTAHEDRAL" -> MeshOptimizer.meshopt_decodeFilterOct(output, count, stride);
                case "QUATERNION" -> MeshOptimizer.meshopt_decodeFilterQuat(output, count, stride);
                case "EXPONENTIAL" -> MeshOptimizer.meshopt_decodeFilterExp(output, count, stride);
                default -> throw error("Unknown EXT_meshopt_compression filter " + filter);
            }
            byte[] decoded = new byte[outputLength];
            output.position(0);
            output.get(decoded);
            int decodedBufferIndex = buffers.size();
            buffers.add(new BufferData(decoded, outputLength));
            return new BufferView(decodedBufferIndex, 0, outputLength, stride);
        } finally {
            if (output != null) MemoryUtil.memFree(output);
            MemoryUtil.memFree(source);
        }
    }

    private BufferData sourceBuffer(int index) {
        if (index < 0 || index >= sourceBufferCount) {
            throw error("Buffer index " + index + " is out of range");
        }
        return buffers.get(index);
    }

    private byte[] bufferBytes(int index) {
        byte[] bytes = indexed(buffers, index, "buffer").bytes();
        if (bytes == null) {
            throw error("Buffer " + index + " is a meshopt placeholder without uncompressed data");
        }
        return bytes;
    }

    private List<Accessor> loadAccessors() {
        List<Accessor> result = new ArrayList<>();
        for (JsonElement element : array(root, "accessors")) {
            JsonObject accessor = element.getAsJsonObject();
            SparseAccessor sparse = null;
            if (accessor.has("sparse")) {
                JsonObject sparseObject = accessor.getAsJsonObject("sparse");
                JsonObject indices = requiredObject(sparseObject, "indices");
                JsonObject values = requiredObject(sparseObject, "values");
                sparse = new SparseAccessor(
                        requiredInt(sparseObject, "count"),
                        requiredInt(indices, "bufferView"),
                        integer(indices, "byteOffset", 0),
                        requiredInt(indices, "componentType"),
                        requiredInt(values, "bufferView"),
                        integer(values, "byteOffset", 0));
            }
            result.add(new Accessor(
                    integer(accessor, "bufferView", -1),
                    integer(accessor, "byteOffset", 0),
                    requiredInt(accessor, "componentType"),
                    booleanValue(accessor, "normalized", false),
                    requiredInt(accessor, "count"),
                    requiredString(accessor, "type"),
                    sparse));
        }
        long total = 0;
        for (Accessor accessor : result) total += 4L * Math.max(0, accessor.count()) * componentCount(accessor.type());
        if (total > ModMetadata.MAX_DECODED_MODEL_BYTES) {
            throw error("The model needs " + (total >> 20) + " MiB of decoded data and the limit is "
                    + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB");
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
            byte[] bytes = source(loadUriBytes(uri));
            return new GltfImageData(bytes, isKtx2(bytes, mime)
                    || !uri.startsWith("data:") && uri.toLowerCase(Locale.ROOT).endsWith(".ktx2"));
        }
        BufferView view = indexed(bufferViews, requiredInt(image, "bufferView"), "buffer view");
        countSource(view.byteLength());
        byte[] bytes = java.util.Arrays.copyOfRange(bufferBytes(view.buffer()), view.byteOffset(),
                view.byteOffset() + view.byteLength());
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
            if (source < 0) {
                throw error("Texture has neither source nor KHR_texture_basisu source");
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
                // An optional fallback must not prevent a valid primary image from loading.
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
                throw error("Node " + nodeIndex + " morph weight count does not match its mesh targets");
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
                float[] times = readFloatAccessor(requiredInt(sampler, "input"), 1);
                if (times.length == 0) {
                    throw error("Animation " + animationIndex + " has an empty input accessor");
                }
                for (int key = 0; key < times.length; key++) {
                    if (!Float.isFinite(times[key]) || times[key] < 0.0F || (key > 0 && times[key] <= times[key - 1])) {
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
                if (targets.get(property)) {
                    throw error("Animation " + animationIndex + " repeats " + path + " on node " + nodeIndex);
                }
                targets.set(property);
                if (node.matrix() != null) {
                    throw error("Animation " + animationIndex + " targets matrix-authored node " + nodeIndex);
                }
                int components = path == GltfAnimation.Path.ROTATION ? 4
                        : path == GltfAnimation.Path.WEIGHTS ? node.weights().length : 3;
                if (components == 0) {
                    throw error("Animation " + animationIndex + " targets weights on a node without morph targets");
                }
                float[] values = path == GltfAnimation.Path.WEIGHTS
                        ? readFloatAccessor(sampler.outputAccessor(), 1)
                        : readFloatAccessor(sampler.outputAccessor(), components);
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
            if (ignored > 0) LOGGER.warn("Ignoring {} channels of animation '{}' in {}, because they do not move a node", ignored, name, location);
            result.add(new GltfAnimation(name, duration, channels));
        }
        return result;
    }

    private List<GltfSkin> loadSkins(List<GltfNode> nodes) {
        JsonArray definitions = array(root, "skins");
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
                float[] values = readFloatAccessor(requiredInt(skin, "inverseBindMatrices"), 16);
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

    private byte[] loadUriBytes(String uri) {
        if (uri.startsWith("data:")) {
            return decodeDataUri(uri, location);
        }
        ResourceLocation target = resolveRelative(uri, location);
        try {
            Resource resource = resourceManager.getResource(target)
                    .orElseThrow(() -> error("Missing glTF dependency " + target));
            try (var input = resource.open()) {
                return readLimited(input, target.toString());
            }
        } catch (IOException exception) {
            throw new GltfLoadException("Failed to read glTF dependency " + target, exception);
        }
    }

    static ResourceLocation resolveRelative(String uri, ResourceLocation location) {
        try {
            URI parsed = URI.create(uri);
            if (parsed.isAbsolute() || parsed.getAuthority() != null || parsed.getQuery() != null || parsed.getFragment() != null) {
                throw error("External URI must be a relative resource-pack path: " + uri, location);
            }
            String decoded = parsed.getPath();
            if (decoded.isEmpty() || decoded.startsWith("/") || decoded.startsWith("\\")) {
                throw error("External URI must name a relative resource-pack path", location);
            }
            int separator = location.getPath().lastIndexOf('/');
            String base = separator < 0 ? "" : location.getPath().substring(0, separator + 1);
            Deque<String> parts = new ArrayDeque<>();
            for (String part : (base + decoded).replace('\\', '/').split("/")) {
                if (part.isEmpty() || ".".equals(part)) {
                    continue;
                }
                if ("..".equals(part)) {
                    if (parts.isEmpty()) {
                        throw error("Relative URI escapes its resource namespace: " + uri, location);
                    }
                    parts.removeLast();
                } else {
                    parts.addLast(part);
                }
            }
            return ResourceLocation.fromNamespaceAndPath(location.getNamespace(), String.join("/", parts));
        } catch (IllegalArgumentException | net.minecraft.ResourceLocationException exception) {
            throw new GltfLoadException("Invalid relative URI " + uri + " in " + location, exception);
        }
    }

    static byte[] decodeDataUri(String uri, ResourceLocation location) {
        int comma = uri.indexOf(',');
        if (comma < 0) {
            throw error("Malformed data URI", location);
        }
        String metadata = uri.substring(5, comma);
        String data = uri.substring(comma + 1);
        try {
            boolean base64 = metadata.endsWith(";base64");
            if (base64 && data.indexOf('%') < 0) {
                return Base64.getDecoder().decode(data);
            }
            byte[] encoded = data.getBytes(StandardCharsets.UTF_8);
            int length = 0;
            for (int index = 0; index < encoded.length; index++) {
                byte value = encoded[index];
                if (value == '%') {
                    if (index + 2 >= encoded.length) {
                        throw new IllegalArgumentException("Truncated percent escape");
                    }
                    int hi = HexFormat.fromHexDigit(encoded[++index]);
                    int lo = HexFormat.fromHexDigit(encoded[++index]);
                    value = (byte) ((hi << 4) | lo);
                }
                encoded[length++] = value;
            }
            byte[] decoded = java.util.Arrays.copyOf(encoded, length);
            return base64 ? Base64.getDecoder().decode(decoded) : decoded;
        } catch (IllegalArgumentException exception) {
            throw new GltfLoadException("Malformed data URI in " + location, exception);
        }
    }

    private static byte[] readLimited(java.io.InputStream input, String resourceName) throws IOException {
        byte[] bytes = input.readNBytes(ModMetadata.MAX_RESOURCE_BYTES + 1);
        if (bytes.length > ModMetadata.MAX_RESOURCE_BYTES) {
            throw new GltfLoadException("glTF resource exceeds the "
                    + (ModMetadata.MAX_RESOURCE_BYTES / 1024 / 1024) + " MiB limit: " + resourceName);
        }
        return bytes;
    }

    // Files can name the same bytes many times, so every copy counts.
    private byte[] source(byte[] bytes) {
        countSource(bytes.length);
        return bytes;
    }

    private void countSource(long bytes) {
        sourceBytes += bytes;
        if (sourceBytes > ModMetadata.MAX_DECODED_MODEL_BYTES) {
            throw error("The buffers and images of the model exceed the limit of " + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB");
        }
    }

    private int reserve(int count, int components, int componentBytes, String subject) {
        int length = checkedArrayLength(count, components, componentBytes, subject);
        decodedBytes += (long) length * componentBytes;
        if (decodedBytes > ModMetadata.MAX_DECODED_MODEL_BYTES) {
            throw error("The model exceeds the limit of " + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB of decoded data");
        }
        return length;
    }

    private static int checkedArrayLength(int count, int components, int componentBytes, String subject) {
        long length = (long) count * components;
        long bytes = length * componentBytes;
        if (count < 0 || components <= 0 || length > Integer.MAX_VALUE
                || bytes > ModMetadata.MAX_DECODED_BUFFER_BYTES) {
            throw new GltfLoadException(subject + " exceeds the decoded buffer limit");
        }
        return (int) length;
    }

    static ParsedContainer parseContainer(byte[] bytes, ResourceLocation location) {
        if (bytes.length >= 4 && ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0) == GLB_MAGIC) {
            if (bytes.length < 12) {
                throw error("GLB header is truncated", location);
            }
            ByteBuffer data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            int magic = data.getInt();
            int version = data.getInt();
            long declaredLength = Integer.toUnsignedLong(data.getInt());
            if (magic != GLB_MAGIC || version != 2 || declaredLength != bytes.length) {
                throw error("Invalid GLB 2.0 header", location);
            }
            String json = null;
            byte[] binary = null;
            int chunkIndex = 0;
            while (data.remaining() >= 8) {
                long chunkLengthLong = Integer.toUnsignedLong(data.getInt());
                int chunkType = data.getInt();
                if (chunkLengthLong > data.remaining() || chunkLengthLong > Integer.MAX_VALUE) {
                    throw error("GLB chunk is out of range", location);
                }
                int chunkLength = (int) chunkLengthLong;
                if (chunkLength % 4 != 0) {
                    throw error("GLB chunk length is not aligned to four bytes", location);
                }
                if (chunkType == JSON_CHUNK) {
                    if (chunkIndex != 0) throw error("GLB JSON chunk must come first", location);
                    json = new String(bytes, data.position(), chunkLength, StandardCharsets.UTF_8);
                } else if (chunkType == BIN_CHUNK) {
                    if (chunkIndex != 1 || json == null) throw error("GLB BIN chunk must follow JSON", location);
                    binary = java.util.Arrays.copyOfRange(bytes, data.position(), data.position() + chunkLength);
                } else if (chunkIndex == 0) {
                    throw error("GLB JSON chunk must come first", location);
                }
                data.position(data.position() + chunkLength);
                chunkIndex++;
            }
            if (json == null || data.hasRemaining()) {
                throw error("GLB has no valid JSON chunk", location);
            }
            return new ParsedContainer(json, binary);
        }
        return new ParsedContainer(new String(bytes, StandardCharsets.UTF_8), null);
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
            requiresMeshopt |= MESHOPT.equals(name);
        }
        List<String> ignored = new ArrayList<>();
        for (JsonElement extension : array(root, "extensionsUsed")) {
            if (!SUPPORTED_EXTENSIONS.contains(extension.getAsString())) ignored.add(extension.getAsString());
        }
        if (!ignored.isEmpty()) LOGGER.info("{} uses optional glTF extensions without support: {}", location, ignored);
        return requiresMeshopt;
    }

    private void validateReadRange(byte[] buffer, BufferView view, int accessorOffset, int count,
                                   int stride, int elementSize) {
        if (count < 0 || view.byteOffset() < 0 || view.byteLength() < 0 || accessorOffset < 0 || stride < elementSize) {
            throw error("Accessor or buffer view contains an invalid range");
        }
        long endInView = count == 0 ? accessorOffset : (long) accessorOffset + (long) (count - 1) * stride + elementSize;
        long absoluteEnd = (long) view.byteOffset() + endInView;
        if (endInView > view.byteLength() || absoluteEnd > buffer.length) {
            throw error("Accessor reads outside its buffer view");
        }
    }

    private float readComponentAsFloat(ByteBuffer data, int offset, int componentType, boolean normalized) {
        return switch (componentType) {
            case 5120 -> normalized ? Math.max(data.get(offset) / 127.0F, -1.0F) : data.get(offset);
            case 5121 -> normalized ? Byte.toUnsignedInt(data.get(offset)) / 255.0F : Byte.toUnsignedInt(data.get(offset));
            case 5122 -> normalized ? Math.max(data.getShort(offset) / 32767.0F, -1.0F) : data.getShort(offset);
            case 5123 -> normalized ? Short.toUnsignedInt(data.getShort(offset)) / 65535.0F : Short.toUnsignedInt(data.getShort(offset));
            case 5125 -> {
                long value = Integer.toUnsignedLong(data.getInt(offset));
                yield normalized ? (float) (value / 4294967295.0) : value;
            }
            case 5126 -> finite(data.getFloat(offset), "accessor");
            default -> throw error("Unsupported accessor component type " + componentType);
        };
    }

    private int componentSize(int componentType) {
        return switch (componentType) {
            case 5120, 5121 -> 1;
            case 5122, 5123 -> 2;
            case 5125, 5126 -> 4;
            default -> throw error("Unsupported accessor component type " + componentType);
        };
    }

    private int componentCount(String type) {
        return switch (type) {
            case "SCALAR" -> 1;
            case "VEC2" -> 2;
            case "VEC3" -> 3;
            case "VEC4" -> 4;
            case "MAT2" -> 4;
            case "MAT3" -> 9;
            case "MAT4" -> 16;
            default -> throw error("Unsupported accessor type " + type);
        };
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
        int[] result = new int[reserve(source.length - 2, 3, Integer.BYTES, "Triangulated indices")];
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
        int[] indices = new int[count];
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

    private JsonArray array(JsonObject object, String name) {
        return object.has(name) ? object.getAsJsonArray(name) : new JsonArray();
    }

    private JsonArray requiredArray(JsonObject object, String name) {
        if (!object.has(name) || !object.get(name).isJsonArray()) {
            throw error("Missing required array " + name);
        }
        return object.getAsJsonArray(name);
    }

    private JsonObject object(JsonObject object, String name) {
        return object.has(name) ? object.getAsJsonObject(name) : new JsonObject();
    }

    private JsonObject requiredObject(JsonObject object, String name) {
        if (!object.has(name) || !object.get(name).isJsonObject()) {
            throw error("Missing required object " + name);
        }
        return object.getAsJsonObject(name);
    }

    private int integer(JsonObject object, String name, int fallback) {
        return object.has(name) ? exactInt(object.get(name), name) : fallback;
    }

    private int exactInt(JsonElement element, String name) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            try {
                return element.getAsBigDecimal().intValueExact();
            } catch (NumberFormatException | ArithmeticException failure) {
                throw error("Integer out of range or fractional: " + name);
            }
        }
        throw error("Expected an integer for " + name);
    }

    private int requiredInt(JsonObject object, String name) {
        if (!object.has(name)) {
            throw error("Missing required integer " + name);
        }
        return exactInt(object.get(name), name);
    }

    private String string(JsonObject object, String name, String fallback) {
        return object.has(name) ? object.get(name).getAsString() : fallback;
    }

    private String requiredString(JsonObject object, String name) {
        if (!object.has(name)) {
            throw error("Missing required string " + name);
        }
        return object.get(name).getAsString();
    }

    private boolean booleanValue(JsonObject object, String name, boolean fallback) {
        return object.has(name) ? object.get(name).getAsBoolean() : fallback;
    }

    private float[] floatArray(JsonObject object, String name, float[] fallback) {
        if (!object.has(name)) {
            return fallback;
        }
        JsonArray values = object.getAsJsonArray(name);
        float[] result = new float[values.size()];
        for (int index = 0; index < values.size(); index++) {
            result[index] = finite(values.get(index).getAsFloat(), name);
        }
        return result;
    }

    private float finite(float value, String field) {
        if (!Float.isFinite(value)) throw error("Non-finite value in " + field);
        return value;
    }

    private Quaternionf rotation(float[] values, int offset) {
        checkRotation(values, offset);
        return new Quaternionf(values[offset], values[offset + 1], values[offset + 2], values[offset + 3]).normalize();
    }

    private void checkRotation(float[] values, int offset) {
        float lengthSquared = 0;
        for (int i = offset; i < offset + 4; i++) lengthSquared += values[i] * values[i];
        if (!Float.isFinite(lengthSquared) || lengthSquared == 0) throw error("Invalid rotation quaternion");
    }

    private float floatValue(JsonObject object, String name, float fallback) {
        return object.has(name) ? finite(object.get(name).getAsFloat(), name) : fallback;
    }

    private <T> T indexed(List<T> values, int index, String type) {
        if (index < 0 || index >= values.size()) {
            throw error("Invalid " + type + " index " + index);
        }
        return values.get(index);
    }

    private GltfLoadException error(String message) {
        return error(message, location);
    }

    private static GltfLoadException error(String message, ResourceLocation location) {
        return new GltfLoadException(message + " in " + location);
    }

    record ParsedContainer(String json, byte[] binaryChunk) {
    }

    private record BufferData(byte[] bytes, int length) {
    }

    private record BufferView(int buffer, int byteOffset, int byteLength, int byteStride) {
    }

    private record Accessor(int bufferView, int byteOffset, int componentType, boolean normalized, int count,
                            String type, SparseAccessor sparse) {
    }

    private record SparseAccessor(int count, int indicesBufferView, int indicesByteOffset,
                                  int indicesComponentType, int valuesBufferView, int valuesByteOffset) {
    }

    private record TextureSource(int image, int fallback, boolean basis, GltfSampler sampler) {
    }

    private record TextureDefinition(ResourceLocation location, GltfSampler sampler) {
    }

    private record AnimationSampler(float[] times, int outputAccessor, GltfAnimation.Interpolation interpolation) {
    }

    private record DracoPrimitiveData(DracoMesh mesh, Map<String, Integer> attributeIds, int[] indices) {
    }
}
