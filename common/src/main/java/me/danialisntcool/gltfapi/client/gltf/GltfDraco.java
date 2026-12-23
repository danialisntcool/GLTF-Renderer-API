package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import dev.fileformat.drako.Draco;
import dev.fileformat.drako.DataType;
import dev.fileformat.drako.DracoMesh;
import dev.fileformat.drako.DracoPointCloud;
import dev.fileformat.drako.PointAttribute;
import net.minecraft.resources.ResourceLocation;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

final class GltfDraco extends GltfJsonReader {
    private final GltfBuffers buffers;

    GltfDraco(ResourceLocation location, GltfBuffers buffers) {
        super(location);
        this.buffers = buffers;
    }

    Primitive decode(JsonObject primitive) {
        if (!primitive.has("extensions")
                || !primitive.getAsJsonObject("extensions").has("KHR_draco_mesh_compression")) {
            return null;
        }
        JsonObject extension = primitive.getAsJsonObject("extensions")
                .getAsJsonObject("KHR_draco_mesh_compression");
        byte[] compressed = buffers.viewBytes(requiredInt(extension, "bufferView"), "Draco buffer view");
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
        int indexCount = buffers.reserve(decodedMesh.getNumFaces(), 3, Integer.BYTES, "Draco indices");
        int[] indices = new int[indexCount];
        int[] face = new int[3];
        for (int faceIndex = 0; faceIndex < decodedMesh.getNumFaces(); faceIndex++) {
            decodedMesh.readFace(faceIndex, face);
            System.arraycopy(face, 0, indices, faceIndex * 3, 3);
        }
        return new Primitive(decodedMesh, Map.copyOf(attributeIds), indices);
    }

    float[] read(JsonObject attributes, String semantic, int components,
                                           Primitive draco) {
        int accessorIndex = requiredInt(attributes, semantic);
        if (draco == null || !draco.attributeIds().containsKey(semantic)) {
            return buffers.readFloatAccessor(accessorIndex, components);
        }
        var accessor = buffers.accessor(accessorIndex, semantic + " accessor");
        if (buffers.componentCount(accessor.type()) != components || accessor.count() != draco.mesh().getNumPoints()) {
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
        float[] result = new float[buffers.reserve(accessor.count(), components, Float.BYTES, "Draco " + semantic + " accessor")];
        float[] entry = new float[components];
        ByteBuffer stored = ByteBuffer.wrap(attribute.getBuffer().getBuffer()).order(ByteOrder.LITTLE_ENDIAN);
        for (int point = 0; point < accessor.count(); point++) {
            value(attribute, attribute.mappedIndex(point), stored, entry);
            for (int component = 0; component < components; component++) {
                result[point * components + component] = normalized(
                        entry[component], accessor.componentType(), accessor.normalized());
            }
        }
        return result;
    }

    // The float getter of the decoder reads four bytes for every value, whatever the attribute stores.
    static void value(PointAttribute attribute, int entry, ByteBuffer stored, float[] result) {
        int type = attribute.getDataType();
        if (type == DataType.FLOAT32) {
            attribute.getValue(entry, result);
            return;
        }
        int start = attribute.getBytePos(entry);
        for (int component = 0; component < result.length; component++) {
            result[component] = switch (type) {
                case DataType.INT8 -> stored.get(start + component);
                case DataType.UINT8, DataType.BOOL -> Byte.toUnsignedInt(stored.get(start + component));
                case DataType.INT16 -> stored.getShort(start + component * 2);
                case DataType.UINT16 -> Short.toUnsignedInt(stored.getShort(start + component * 2));
                case DataType.INT32 -> stored.getInt(start + component * 4);
                case DataType.UINT32 -> Integer.toUnsignedLong(stored.getInt(start + component * 4));
                default -> throw new GltfLoadException("Unsupported Draco data type " + type);
            };
        }
    }

    private float normalized(float value, int componentType, boolean normalized) {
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

    record Primitive(DracoMesh mesh, Map<String, Integer> attributeIds, int[] indices) {
    }
}
