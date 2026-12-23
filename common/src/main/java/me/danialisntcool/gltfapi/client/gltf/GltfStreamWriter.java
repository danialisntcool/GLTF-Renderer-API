package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Vertices;
import com.mojang.blaze3d.vertex.BufferBuilder;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class GltfStreamWriter {
    private static ByteBuffer unique;
    private static ByteBuffer expanded;
    private static final java.util.Map<TemplateKey, byte[]> TEMPLATES = new java.util.LinkedHashMap<>(16, 0.75F, true);
    private static long templateBytes;

    private GltfStreamWriter() {
    }

    static boolean append(BufferBuilder builder, GltfPrimitive primitive, GltfDeformedGeometry geometry,
                          Matrix4f pose, Matrix3f normal, int[] indices, int light, int overlay, boolean pbr) {
        int stride = stride(primitive, pbr);
        long sourceBytes = (long) geometry.positions().length / 3 * stride;
        long outputBytes = (long) indices.length * stride;
        if (sourceBytes + outputBytes > ModMetadata.STAGING_BYTES) {
            int capacity = Math.min(16383, indices.length);
            expanded = ensure(expanded, capacity * stride);
            for (int start = 0; start < indices.length; start += capacity) {
                int count = Math.min(capacity, indices.length - start);
                writeRange(primitive, geometry, pose, normal, light, overlay, pbr, expanded, stride,
                        null, indices, start, count);
                Vertices.bulk(builder, expanded);
            }
            GltfRenderMetrics.stream(indices.length, indices.length);
            return true;
        }
        ByteBuffer vertices = indexed(primitive, geometry, pose, normal, light, overlay, pbr);
        if (vertices == null) return false;
        expanded = ensure(expanded, (int) outputBytes);
        long source = MemoryUtil.memAddress(vertices);
        long destination = MemoryUtil.memAddress(expanded);
        for (int index : indices) {
            MemoryUtil.memCopy(source + (long) index * stride, destination, stride);
            destination += stride;
        }
        expanded.position(0).limit((int) outputBytes);
        Vertices.bulk(builder, expanded);
        GltfRenderMetrics.stream(geometry.positions().length / 3, indices.length);
        return true;
    }

    static int stride(GltfPrimitive primitive, boolean pbr) {
        return !pbr ? 36 : primitive.extended() ? 72 : 44;
    }

    static float materialScale(Matrix4f pose) {
        return (float) Math.cbrt(Math.abs(pose.determinant3x3()));
    }

    static void tangent(GltfDeformedGeometry geometry, int vertex, Matrix4f pose, float handedness, Vector4f output) {
        float[] tangents = geometry.tangents();
        if (tangents == null) {
            output.set(0);
            return;
        }
        int offset = vertex * 4;
        float x = tangents[offset], y = tangents[offset + 1], z = tangents[offset + 2];
        float tx = pose.m00() * x + pose.m10() * y + pose.m20() * z;
        float ty = pose.m01() * x + pose.m11() * y + pose.m21() * z;
        float tz = pose.m02() * x + pose.m12() * y + pose.m22() * z;
        float length = tx * tx + ty * ty + tz * tz;
        float inverse = length > 0 ? (float) (1 / Math.sqrt(length)) : 0;
        output.set(tx * inverse, ty * inverse, tz * inverse, tangents[offset + 3] * handedness);
    }

    static ByteBuffer indexed(GltfPrimitive primitive, GltfDeformedGeometry geometry,
                              Matrix4f pose, Matrix3f normal, int light, int overlay, boolean pbr) {
        int stride = stride(primitive, pbr);
        int vertexCount = geometry.positions().length / 3;
        long bytes = (long) vertexCount * stride;
        if (bytes > ModMetadata.STAGING_BYTES) return null;
        unique = ensure(unique, (int) bytes);
        byte[] template = template(primitive, pbr, vertexCount, stride);
        writeRange(primitive, geometry, pose, normal, light, overlay, pbr, unique, stride,
                template, null, 0, vertexCount);
        return unique;
    }

    static ByteBuffer indexedRange(GltfPrimitive primitive, GltfDeformedGeometry geometry, Matrix4f pose,
                                   Matrix3f normal, int light, int overlay, boolean pbr, int start, int count) {
        int stride = stride(primitive, pbr);
        unique = ensure(unique, count * stride);
        writeRange(primitive, geometry, pose, normal, light, overlay, pbr, unique, stride, null, null, start, count);
        return unique;
    }

    static void writeRange(GltfPrimitive primitive, GltfDeformedGeometry geometry, Matrix4f pose, Matrix3f normal,
                           int light, int overlay, boolean pbr, ByteBuffer target, int stride, byte[] template,
                           int[] indices, int start, int count) {
        boolean extended = pbr && primitive.extended();
        Vector4f tangent = extended ? new Vector4f() : null;
        float scale = extended ? materialScale(pose) : 1;
        float handedness = extended && pose.determinant3x3() < 0 ? -1 : 1;
        target.clear().limit(count * stride);
        if (template != null) target.put(template).position(0);
        long address = MemoryUtil.memAddress(target);
        float[] positions = geometry.positions();
        float[] normals = geometry.normals();
        float[] uv = pbr ? primitive.textureCoordinates() : primitive.compatibleUvs();
        float[] uv1 = primitive.secondaryTextureCoordinates();
        float[] colors = primitive.colors();
        GltfMaterial material = primitive.material();
        boolean white = pbr || GltfShaderMaterialTextures.bakesTint(material);
        float red = white ? 1.0F : material.compatibleRed();
        float green = white ? 1.0F : material.compatibleGreen();
        float blue = white ? 1.0F : material.compatibleBlue();
        float alpha = pbr ? 1.0F : material.compatibleAlpha();
        int packedLight = material.unlit() && !pbr ? 15728880 : light;
        for (int i = 0; i < count; i++) {
            int index = indices == null ? start + i : indices[start + i];
            int vector = index * 3;
            int texture = index * 2;
            int color = index * 4;
            float x = positions[vector];
            float y = positions[vector + 1];
            float z = positions[vector + 2];
            MemoryUtil.memPutFloat(address, pose.m00() * x + pose.m10() * y + pose.m20() * z + pose.m30());
            MemoryUtil.memPutFloat(address + 4, pose.m01() * x + pose.m11() * y + pose.m21() * z + pose.m31());
            MemoryUtil.memPutFloat(address + 8, pose.m02() * x + pose.m12() * y + pose.m22() * z + pose.m32());
            if (template == null) {
            MemoryUtil.memPutByte(address + 12, (byte) ((pbr ? colors[color] : GltfMaterial.srgb(colors[color] * red)) * 255.0F));
            MemoryUtil.memPutByte(address + 13, (byte) ((pbr ? colors[color + 1] : GltfMaterial.srgb(colors[color + 1] * green)) * 255.0F));
            MemoryUtil.memPutByte(address + 14, (byte) ((pbr ? colors[color + 2] : GltfMaterial.srgb(colors[color + 2] * blue)) * 255.0F));
            MemoryUtil.memPutByte(address + 15, (byte) (colors[color + 3] * alpha * 255.0F));
            MemoryUtil.memPutFloat(address + 16, uv[texture]);
            MemoryUtil.memPutFloat(address + 20, uv[texture + 1]);
            }
            MemoryUtil.memPutInt(address + 24, overlay);
            MemoryUtil.memPutInt(address + 28, packedLight);
            x = normals[vector];
            y = normals[vector + 1];
            z = normals[vector + 2];
            float nx = normal.m00() * x + normal.m10() * y + normal.m20() * z;
            float ny = normal.m01() * x + normal.m11() * y + normal.m21() * z;
            float nz = normal.m02() * x + normal.m12() * y + normal.m22() * z;
            float length = nx * nx + ny * ny + nz * nz;
            float inverse = length > 0.0F ? (float) (1.0 / Math.sqrt(length)) : 0.0F;
            MemoryUtil.memPutByte(address + 32, normalByte(nx * inverse));
            MemoryUtil.memPutByte(address + 33, normalByte(ny * inverse));
            MemoryUtil.memPutByte(address + 34, normalByte(nz * inverse));
            MemoryUtil.memPutByte(address + 35, (byte) 0);
            if (pbr && template == null) {
                MemoryUtil.memPutFloat(address + 36, uv1[texture]);
                MemoryUtil.memPutFloat(address + 40, uv1[texture + 1]);
            }
            if (extended) {
                tangent(geometry, index, pose, handedness, tangent);
                MemoryUtil.memPutShort(address + 44, GltfPrimitive.snorm16(tangent.x));
                MemoryUtil.memPutShort(address + 46, GltfPrimitive.snorm16(tangent.y));
                MemoryUtil.memPutShort(address + 48, GltfPrimitive.snorm16(tangent.z));
                MemoryUtil.memPutShort(address + 50, GltfPrimitive.snorm16(tangent.w));
                float[] third = primitive.uvs(2), fourth = primitive.uvs(3);
                MemoryUtil.memPutFloat(address + 52, third[texture]);
                MemoryUtil.memPutFloat(address + 56, third[texture + 1]);
                MemoryUtil.memPutFloat(address + 60, fourth[texture]);
                MemoryUtil.memPutFloat(address + 64, fourth[texture + 1]);
                MemoryUtil.memPutFloat(address + 68, scale);
            }
            address += stride;
        }
    }

    private static byte[] template(GltfPrimitive primitive, boolean pbr, int vertexCount, int stride) {
        long size = (long) vertexCount * stride;
        if (size > ModMetadata.STATIC_ATTRIBUTE_CACHE_BYTES || size == 0) return null;
        TemplateKey key = new TemplateKey(pbr ? primitive.geometryOwner() : primitive.shaderVertexOwner(), stride);
        byte[] cached = TEMPLATES.get(key);
        if (cached != null) return cached;
        while (templateBytes + size > ModMetadata.STATIC_ATTRIBUTE_CACHE_BYTES && !TEMPLATES.isEmpty()) {
            var iterator = TEMPLATES.entrySet().iterator();
            templateBytes -= iterator.next().getValue().length;
            iterator.remove();
        }
        ByteBuffer data = ByteBuffer.allocate((int) size).order(ByteOrder.nativeOrder());
        float[] uv = pbr ? primitive.textureCoordinates() : primitive.compatibleUvs();
        float[] uv1 = primitive.secondaryTextureCoordinates();
        float[] colors = primitive.colors();
        GltfMaterial material = primitive.material();
        boolean white = pbr || GltfShaderMaterialTextures.bakesTint(material);
        float red = white ? 1 : material.compatibleRed(), green = white ? 1 : material.compatibleGreen();
        float blue = white ? 1 : material.compatibleBlue(), alpha = pbr ? 1 : material.compatibleAlpha();
        for (int index = 0; index < vertexCount; index++) {
            int offset = index * stride;
            int color = index * 4;
            data.put(offset + 12, (byte) ((pbr ? colors[color] : GltfMaterial.srgb(colors[color] * red)) * 255));
            data.put(offset + 13, (byte) ((pbr ? colors[color + 1] : GltfMaterial.srgb(colors[color + 1] * green)) * 255));
            data.put(offset + 14, (byte) ((pbr ? colors[color + 2] : GltfMaterial.srgb(colors[color + 2] * blue)) * 255));
            data.put(offset + 15, (byte) (colors[color + 3] * alpha * 255));
            data.putFloat(offset + 16, uv[index * 2]);
            data.putFloat(offset + 20, uv[index * 2 + 1]);
            if (pbr) {
                data.putFloat(offset + 36, uv1[index * 2]);
                data.putFloat(offset + 40, uv1[index * 2 + 1]);
            }
        }
        cached = data.array();
        TEMPLATES.put(key, cached);
        templateBytes += size;
        return cached;
    }

    private static byte normalByte(float value) {
        return (byte) (Math.max(-1.0F, Math.min(1.0F, value)) * 127.0F);
    }

    private static ByteBuffer ensure(ByteBuffer buffer, int bytes) {
        if (buffer != null && buffer.capacity() >= bytes) return buffer.clear();
        int capacity = Math.min(ModMetadata.STAGING_BYTES, Math.max(bytes, Math.max(4096,
                buffer == null ? 0 : buffer.capacity() * 2)));
        return (buffer == null ? MemoryUtil.memAlloc(capacity) : MemoryUtil.memRealloc(buffer, capacity))
                .clear().order(ByteOrder.nativeOrder());
    }

    static void clear() {
        if (unique != null) MemoryUtil.memFree(unique);
        if (expanded != null) MemoryUtil.memFree(expanded);
        unique = null;
        expanded = null;
        TEMPLATES.clear();
        templateBytes = 0;
    }

    private record TemplateKey(GltfPrimitive primitive, int stride) {
    }
}
