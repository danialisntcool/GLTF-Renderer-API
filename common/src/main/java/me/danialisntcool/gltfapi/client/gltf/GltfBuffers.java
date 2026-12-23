package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.meshoptimizer.MeshOptimizer;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class GltfBuffers extends GltfJsonReader {
    static final List<String> MESHOPT = List.of("KHR_meshopt_compression", "EXT_meshopt_compression");

    private final ResourceManager resourceManager;
    private final JsonObject root;
    private final boolean meshoptRequired;
    private final List<BufferData> buffers;
    private final int sourceBufferCount;
    private final List<BufferView> bufferViews;
    private final List<Accessor> accessors;
    private final Map<Integer, float[]> decodedAccessors = new HashMap<>();
    private long decodedBytes;
    private long sourceBytes;

    GltfBuffers(ResourceManager resourceManager, ResourceLocation location, JsonObject root, byte[] binaryChunk, boolean meshoptRequired) {
        super(location);
        this.resourceManager = resourceManager;
        this.root = root;
        this.meshoptRequired = meshoptRequired;
        buffers = loadBuffers(binaryChunk);
        sourceBufferCount = buffers.size();
        bufferViews = loadBufferViews();
        accessors = loadAccessors();
    }

    Accessor accessor(int index, String subject) {
        return indexed(accessors, index, subject);
    }

    byte[] viewBytes(int index, String subject) {
        BufferView view = indexed(bufferViews, index, subject);
        return java.util.Arrays.copyOfRange(bufferBytes(view.buffer()), view.byteOffset(), view.byteOffset() + view.byteLength());
    }

    float[] readFloatAccessor(int accessorIndex, int expectedComponents) {
        float[] known = decodedAccessors.get(accessorIndex);
        if (known == null) {
            known = decodeFloatAccessor(accessorIndex, expectedComponents);
            decodedAccessors.put(accessorIndex, known);
        } else if (componentCount(accessors.get(accessorIndex).type()) != expectedComponents) {
            throw error("Accessor " + accessorIndex + " is used with different component counts");
        }
        return known;
    }

    float[] decodeFloatAccessor(int accessorIndex, int expectedComponents) {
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

    int[] readIndexAccessor(int accessorIndex) {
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

    void applySparseFloats(int accessorIndex, Accessor accessor, float[] result, int components) {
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

    void applySparseIndices(int accessorIndex, Accessor accessor, int[] result) {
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

    int[] readSparseTargetIndices(int accessorIndex, int accessorCount, SparseAccessor sparse) {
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

    int readUnsignedInt(ByteBuffer data, int offset, int componentType, String label) {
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

    List<BufferData> loadBuffers(byte[] binaryChunk) {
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

    List<BufferView> loadBufferViews() {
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
            JsonObject compression = meshopt(extensions);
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

    static JsonObject meshopt(JsonObject extensions) {
        if (extensions != null) for (String name : MESHOPT) if (extensions.has(name)) return extensions.getAsJsonObject(name);
        return null;
    }

    BufferView decodeMeshoptBufferView(BufferView parent, JsonObject extension) {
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
        if ("ATTRIBUTES".equals(mode) && (sourceBytes[sourceOffset] & 255) == 0xa1) {
            throw error("The model uses the newer Meshopt vertex format, which cannot be read here. Export it with EXT_meshopt_compression");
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
            return new BufferView(decodedBufferIndex, 0, outputLength, parent.byteStride());
        } finally {
            if (output != null) MemoryUtil.memFree(output);
            MemoryUtil.memFree(source);
        }
    }

    BufferData sourceBuffer(int index) {
        if (index < 0 || index >= sourceBufferCount) {
            throw error("Buffer index " + index + " is out of range");
        }
        return buffers.get(index);
    }

    byte[] bufferBytes(int index) {
        byte[] bytes = indexed(buffers, index, "buffer").bytes();
        if (bytes == null) {
            throw error("Buffer " + index + " is a meshopt placeholder without uncompressed data");
        }
        return bytes;
    }

    List<Accessor> loadAccessors() {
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

    byte[] loadUriBytes(String uri) {
        if (uri.startsWith("data:")) {
            return GltfContainer.decodeDataUri(uri, location);
        }
        ResourceLocation target = GltfContainer.resolveRelative(uri, location);
        try {
            Resource resource = resourceManager.getResource(target)
                    .orElseThrow(() -> error("Missing glTF dependency " + target));
            try (var input = resource.open()) {
                return GltfContainer.readLimited(input, target.toString());
            }
        } catch (IOException exception) {
            throw new GltfLoadException("Failed to read glTF dependency " + target, exception);
        }
    }

    byte[] source(byte[] bytes) {
        countSource(bytes.length);
        return bytes;
    }

    void countSource(long bytes) {
        sourceBytes += bytes;
        if (sourceBytes > ModMetadata.MAX_DECODED_MODEL_BYTES) {
            throw error("The buffers and images of the model exceed the limit of " + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB");
        }
    }

    int reserve(int count, int components, int componentBytes, String subject) {
        int length = checkedArrayLength(count, components, componentBytes, subject);
        decodedBytes += (long) length * componentBytes;
        if (decodedBytes > ModMetadata.MAX_DECODED_MODEL_BYTES) {
            throw error("The model exceeds the limit of " + (ModMetadata.MAX_DECODED_MODEL_BYTES >> 20) + " MiB of decoded data");
        }
        return length;
    }

    static int checkedArrayLength(int count, int components, int componentBytes, String subject) {
        long length = (long) count * components;
        long bytes = length * componentBytes;
        if (count < 0 || components <= 0 || length > Integer.MAX_VALUE
                || bytes > ModMetadata.MAX_DECODED_BUFFER_BYTES) {
            throw new GltfLoadException(subject + " exceeds the decoded buffer limit");
        }
        return (int) length;
    }

    void validateReadRange(byte[] buffer, BufferView view, int accessorOffset, int count,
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

    float readComponentAsFloat(ByteBuffer data, int offset, int componentType, boolean normalized) {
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

    int componentSize(int componentType) {
        return switch (componentType) {
            case 5120, 5121 -> 1;
            case 5122, 5123 -> 2;
            case 5125, 5126 -> 4;
            default -> throw error("Unsupported accessor component type " + componentType);
        };
    }

    int componentCount(String type) {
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

    record BufferData(byte[] bytes, int length) {
    }

    record BufferView(int buffer, int byteOffset, int byteLength, int byteStride) {
    }

    record Accessor(int bufferView, int byteOffset, int componentType, boolean normalized, int count,
                            String type, SparseAccessor sparse) {
    }

    record SparseAccessor(int count, int indicesBufferView, int indicesByteOffset,
                                  int indicesComponentType, int valuesBufferView, int valuesByteOffset) {
    }
}
