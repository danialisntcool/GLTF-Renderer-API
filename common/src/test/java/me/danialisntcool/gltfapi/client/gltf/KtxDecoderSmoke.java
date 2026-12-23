package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.util.ktx.KTX;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

public final class KtxDecoderSmoke {
    private KtxDecoderSmoke() {
    }

    public static void main(String[] arguments) throws Exception {
        byte[] encoded = Files.readAllBytes(Path.of(arguments[0]));
        try (KtxImage image = KtxImage.read(encoded, Integer.MAX_VALUE)) {
            if (!image.needsTranscoding()) {
                throw new IllegalStateException("Fixture is not BasisU compressed");
            }
        }
        if (!GLFW.glfwInit()) {
            throw new IllegalStateException("Could not initialize OpenGL for KTX2 upload");
        }
        long window = 0;
        try {
            GLFW.glfwWindowHint(GLFW.GLFW_VISIBLE, GLFW.GLFW_FALSE);
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MAJOR, 3);
            GLFW.glfwWindowHint(GLFW.GLFW_CONTEXT_VERSION_MINOR, 2);
            GLFW.glfwWindowHint(GLFW.GLFW_OPENGL_PROFILE, GLFW.GLFW_OPENGL_CORE_PROFILE);
            window = GLFW.glfwCreateWindow(16, 16, "glTF KTX2 upload", 0, 0);
            if (window == 0) throw new IllegalStateException("Could not create an OpenGL 3.2 context");
            GLFW.glfwMakeContextCurrent(window);
            GL.createCapabilities();
            RenderSystem.initRenderThread();
            var limits = GltfTextureDecoder.Limits.currentGpu();
            verify(encoded, limits);
            if (limits.basisFormat() != KTX.KTX_TTF_RGBA32)
                verify(encoded, new GltfTextureDecoder.Limits(limits.maxDimension(), KTX.KTX_TTF_RGBA32));
            if (limits.basisFormat() != KTX.KTX_TTF_BC3_RGBA && GL.getCapabilities().GL_EXT_texture_compression_s3tc)
                verify(encoded, new GltfTextureDecoder.Limits(limits.maxDimension(), KTX.KTX_TTF_BC3_RGBA));
            KtxFormatsSmoke.run(limits);
            GltfTextureStreamingSmoke.run(limits);
        } finally {
            if (window != 0) GLFW.glfwDestroyWindow(window);
            GLFW.glfwTerminate();
        }
    }

    private static void verify(byte[] encoded, GltfTextureDecoder.Limits limits) throws Exception {
        GL11.glPixelStorei(GL11.GL_UNPACK_ALIGNMENT, 8);
        GL11.glPixelStorei(GL11.GL_UNPACK_ROW_LENGTH, 13);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_PIXELS, 2);
        GL11.glPixelStorei(GL11.GL_UNPACK_SKIP_ROWS, 1);
        int callerTexture = GL11.glGenTextures();
        GlStateManager._bindTexture(callerTexture);
        try (GltfTextureDecoder.Decoded decoded = CompletableFuture
                .supplyAsync(() -> {
                    try {
                        return GltfTextureDecoder.decode(new GltfImageData(encoded, true), limits);
                    } catch (IOException failure) {
                        throw new CompletionException(failure);
                    }
                }).join();
             GltfUploadedTexture texture = GltfTextureDecoder.upload(decoded, GltfSampler.DEFAULT)) {
            if (GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D) != callerTexture) {
                throw new IllegalStateException("KTX2 upload changed the caller's texture binding");
            }
            if (GL11.glGetInteger(GL11.GL_UNPACK_ROW_LENGTH) != 13 || GL11.glGetInteger(GL11.GL_UNPACK_ALIGNMENT) != 8
                    || GL11.glGetInteger(GL11.GL_UNPACK_SKIP_ROWS) != 1 || GL11.glGetInteger(GL11.GL_UNPACK_SKIP_PIXELS) != 2)
                throw new IllegalStateException("KTX2 upload changed pixel unpack state");
            texture.setFilter(false, false);
            int expected = texture.hasMipmaps() ? GL11.GL_LINEAR_MIPMAP_LINEAR : GL11.GL_LINEAR;
            if (GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER) != expected)
                throw new IllegalStateException("KTX2 filter does not match available mip levels");
            int width = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
            int height = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
            var header = java.nio.ByteBuffer.wrap(encoded).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            for (int level = 0; level < Math.max(1, header.getInt(40)); level++) {
                if (GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_WIDTH)
                        != Math.max(1, header.getInt(20) >> level)
                        || GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, level, GL11.GL_TEXTURE_HEIGHT)
                        != Math.max(1, header.getInt(24) >> level)) {
                    throw new IllegalStateException("Unexpected KTX2 mip dimensions at level " + level);
                }
            }
            if (width <= 0 || height <= 0 || GL11.glGetError() != GL11.GL_NO_ERROR) {
                throw new IllegalStateException("Invalid KTX2 GPU upload " + width + "x" + height);
            }
            GltfTextureStreamingSmoke.compare(decoded, texture);
            int edge = Math.max(1, Math.max(width, height) / 4);
            try (var preview = GltfTextureDecoder.decode(new GltfImageData(encoded, true), limits, edge);
                 var smaller = GltfTextureDecoder.upload(preview, GltfSampler.DEFAULT)) {
                if (!preview.layout().equals(decoded.layout()) || preview.layout().edge(preview.drop()) > edge)
                    throw new IllegalStateException("KTX2 preview size or format mismatch");
                GltfTextureStreamingSmoke.compare(preview, smaller);
            }
            System.out.println("KTX2 uploaded " + width + "x" + height + " format " + limits.basisFormat() + " on LWJGL " + org.lwjgl.Version.getVersion());
        } finally {
            GlStateManager._deleteTexture(callerTexture);
        }
    }
}
