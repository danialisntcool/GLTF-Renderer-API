package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.ktx.KTX;

import java.io.IOException;
import java.nio.ByteBuffer;

final class GltfTextureDecoder {
    private GltfTextureDecoder() {
    }

    record Limits(int maxDimension, int basisFormat) {
        static Limits currentGpu() {
            RenderSystem.assertOnRenderThreadOrInit();
            var capabilities = GL.getCapabilities();
            int basisFormat = KTX.KTX_TTF_RGBA32;
            if (capabilities.GL_ARB_texture_compression_bptc) {
                basisFormat = KTX.KTX_TTF_BC7_RGBA;
            } else if (capabilities.GL_EXT_texture_compression_s3tc) {
                basisFormat = KTX.KTX_TTF_BC3_RGBA;
            }
            return new Limits(GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE), basisFormat);
        }
    }

    static Decoded decode(GltfImageData source, Limits limits) throws IOException {
        if (!source.ktx2()) {
            return decodeRgba(source.bytes(), limits.maxDimension());
        }
        KtxImage image = KtxImage.read(source.bytes(), limits.maxDimension());
        try {
            if (image.needsTranscoding()) {
                image.transcode(limits.basisFormat());
            }
            return new DecodedKtx(image);
        } catch (IOException | RuntimeException | LinkageError failure) {
            image.close();
            throw failure;
        }
    }

    private static Decoded decodeRgba(byte[] encoded, int maxDimension) throws IOException {
        if (encoded.length == 0) {
            throw new IOException("Empty glTF image");
        }
        ByteBuffer buffer = MemoryUtil.memAlloc(encoded.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            buffer.put(encoded).flip();
            var width = stack.mallocInt(1);
            var height = stack.mallocInt(1);
            if (!STBImage.stbi_info_from_memory(buffer, width, height, stack.mallocInt(1))) {
                throw new IOException("Could not read glTF image dimensions");
            }
            validateDimensions(width.get(0), height.get(0), maxDimension);
            return new DecodedRgba(NativeImage.read(buffer));
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    static void validateDimensions(int width, int height, int maxDimension) throws IOException {
        if (width <= 0 || height <= 0 || width > maxDimension || height > maxDimension) {
            throw new IOException("Invalid glTF texture dimensions " + width + "x" + height
                    + " (GPU limit " + maxDimension + ")");
        }
        if ((long) width * height > ModMetadata.MAX_DECODED_BUFFER_BYTES / 4) {
            throw new IOException("glTF texture exceeds the decoded image size limit: " + width + "x" + height);
        }
    }

    interface Decoded extends AutoCloseable {
        GltfUploadedTexture upload(GltfSampler sampler) throws IOException;

        @Override
        void close();
    }

    static GltfUploadedTexture upload(Decoded decoded, GltfSampler sampler) throws IOException {
        RenderSystem.assertOnRenderThreadOrInit();
        int previousBinding = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        try {
            return decoded.upload(sampler);
        } finally {
            GlStateManager._bindTexture(previousBinding);
            // KTX can bind a texture directly, bypassing Minecraft's binding cache.
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, previousBinding);
        }
    }

    private record DecodedRgba(NativeImage image) implements Decoded {
        @Override
        public GltfUploadedTexture upload(GltfSampler sampler) {
            return GltfUploadedTexture.upload(image, sampler);
        }

        @Override
        public void close() {
            image.close();
        }
    }

    private record DecodedKtx(KtxImage image) implements Decoded {
        @Override
        public GltfUploadedTexture upload(GltfSampler sampler) throws IOException {
            return GltfUploadedTexture.upload(image, sampler);
        }

        @Override
        public void close() {
            image.close();
        }
    }
}
