package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.stb.STBImage;
import org.lwjgl.stb.STBImageResize;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.ktx.KTX;

import java.io.IOException;
import java.nio.ByteBuffer;

final class GltfTextureDecoder {
    private GltfTextureDecoder() {}

    // Without decode control an sRGB image could not be read by entity shaders, so images then stay in plain RGBA.
    record Limits(int maxDimension, int basisFormat, boolean srgbControl) {
        Limits(int maxDimension, int basisFormat) {
            this(maxDimension, basisFormat, false);
        }

        static Limits currentGpu() {
            RenderSystem.assertOnRenderThreadOrInit();
            var capabilities = GL.getCapabilities();
            int basisFormat = KTX.KTX_TTF_RGBA32;
            if (capabilities.GL_ARB_texture_compression_bptc) {
                basisFormat = KTX.KTX_TTF_BC7_RGBA;
            } else if (capabilities.GL_EXT_texture_compression_s3tc) {
                basisFormat = KTX.KTX_TTF_BC3_RGBA;
            }
            return new Limits(GL11.glGetInteger(GL11.GL_MAX_TEXTURE_SIZE), basisFormat, capabilities.GL_EXT_texture_sRGB_decode);
        }
    }

    record Decoded(GltfTextureLayout layout, int drop, int format, boolean srgb, ByteBuffer[] pixels,
                   Runnable release) implements AutoCloseable {
        @Override public void close() { release.run(); }
    }

    static Decoded decode(GltfImageData source, Limits limits) throws IOException {
        return decode(source, limits, limits.maxDimension());
    }

    static Decoded decode(GltfImageData source, Limits limits, int edge) throws IOException {
        return decode(source, limits, edge, false);
    }

    static Decoded pixel(int abgr) {
        return pixels(1, abgr);
    }

    static Decoded pixels(int size, int... abgr) {
        ByteBuffer data = MemoryUtil.memAlloc(size * size * 4);
        for (int color : abgr) data.putInt(color);
        data.flip();
        return new Decoded(GltfTextureLayout.rgba(size, size), 0, GL11.GL_RGBA8, false, new ByteBuffer[]{data}, () -> MemoryUtil.memFree(data));
    }

    static Decoded decode(GltfImageData source, Limits limits, int edge, boolean color) throws IOException {
        if (edge < 1) throw new IllegalArgumentException("Texture edge must be positive");
        if (!source.ktx2()) return decodeRgba(source.bytes(), limits.maxDimension(), edge, color, color && limits.srgbControl());
        KtxImage image = KtxImage.read(source.bytes(), limits.maxDimension());
        boolean retain = false;
        try {
            boolean basis = image.needsTranscoding();
            int levels = image.levels();
            int width = image.width(), height = image.height();
            if (levels < 1 || image.dataSize() <= 0) throw new IOException("Empty KTX2 mip chain");
            boolean resize = Math.max(width, height) >> (levels - 1) > edge;
            if (basis) image.transcode(resize ? KTX.KTX_TTF_RGBA32 : limits.basisFormat());
            boolean srgb = color && limits.srgbControl() && image.decodesSrgb();
            int format = image.internalFormat(srgb), channels = image.channels();
            int blocks = basis ? (limits.basisFormat() == KTX.KTX_TTF_RGBA32 ? 0 : 16) : image.blockBytes();
            var layout = new GltfTextureLayout(width, height, levels, blocks, basis || channels > 0);
            int drop = layout.dropFor(edge);
            boolean expand = channels > 0 && channels < 4;
            if (drop >= levels) {
                int last = levels - 1;
                ByteBuffer smallest = expand ? image.expanded(last) : image.level(last, 0);
                try {
                    return resized(smallest, layout.width(last), layout.height(last), layout, drop, format, srgb, color);
                } finally {
                    if (expand) MemoryUtil.memFree(smallest);
                }
            }
            ByteBuffer[] pixels = new ByteBuffer[levels - drop];
            if (expand) {
                Runnable release = () -> {
                    for (ByteBuffer level : pixels) if (level != null) MemoryUtil.memFree(level);
                };
                try {
                    for (int level = drop; level < levels; level++) pixels[level - drop] = image.expanded(level);
                } catch (IOException | RuntimeException failure) {
                    release.run();
                    throw failure;
                }
                return new Decoded(layout, drop, format, srgb, pixels, release);
            }
            for (int level = drop; level < levels; level++) pixels[level - drop] = image.level(level, blocks);
            retain = true;
            return new Decoded(layout, drop, format, srgb, pixels, image::close);
        } finally {
            if (!retain) image.close();
        }
    }

    private static Decoded decodeRgba(byte[] encoded, int maxDimension, int edge, boolean color, boolean srgb) throws IOException {
        if (encoded.length == 0) throw new IOException("Empty glTF image");
        ByteBuffer buffer = MemoryUtil.memAlloc(encoded.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            buffer.put(encoded).flip();
            var width = stack.mallocInt(1);
            var height = stack.mallocInt(1);
            var channels = stack.mallocInt(1);
            if (!STBImage.stbi_info_from_memory(buffer, width, height, channels)) {
                throw new IOException("Could not read glTF image dimensions");
            }
            validateDimensions(width.get(0), height.get(0), maxDimension);
            ByteBuffer pixels = STBImage.stbi_load_from_memory(buffer, width, height, channels, 4);
            if (pixels == null) throw new IOException("Could not decode glTF image: " + STBImage.stbi_failure_reason());
            boolean retain = false;
            try {
                validateDimensions(width.get(0), height.get(0), maxDimension);
                var layout = GltfTextureLayout.rgba(width.get(0), height.get(0));
                int drop = layout.dropFor(edge);
                int format = srgb ? GL21.GL_SRGB8_ALPHA8 : GL11.GL_RGBA8;
                if (drop != 0) return resized(pixels, layout.width(), layout.height(), layout, drop, format, srgb, color);
                retain = true;
                return new Decoded(layout, 0, format, srgb, new ByteBuffer[]{pixels},
                        () -> STBImage.stbi_image_free(pixels));
            } finally {
                if (!retain) STBImage.stbi_image_free(pixels);
            }
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    private static Decoded resized(ByteBuffer pixels, int w, int h, GltfTextureLayout layout,
                                   int drop, int format, boolean srgb, boolean color) throws IOException {
        int targetWidth = layout.width(drop), targetHeight = layout.height(drop);
        ByteBuffer result = MemoryUtil.memAlloc(targetWidth * targetHeight * 4);
        try {
            if (w % targetWidth == 0 && h % targetHeight == 0) {
                boxFilter(pixels, w, h, result, targetWidth, targetHeight, color);
            } else if (!(color ? STBImageResize.stbir_resize_uint8_srgb(pixels, w, h, 0, result, targetWidth, targetHeight, 0, 4, 3, 0)
                    : STBImageResize.stbir_resize_uint8(pixels, w, h, 0, result, targetWidth, targetHeight, 0, 4))) {
                throw new IOException("Could not resize glTF texture");
            }
            return new Decoded(layout, drop, format, srgb, new ByteBuffer[]{result}, () -> MemoryUtil.memFree(result));
        } catch (IOException | RuntimeException | LinkageError failure) {
            MemoryUtil.memFree(result);
            throw failure;
        }
    }

    private static final int[] LINEAR = new int[256];
    private static final byte[] ENCODED = new byte[4097];

    static {
        for (int value = 0; value < 256; value++) {
            double encoded = value / 255.0;
            LINEAR[value] = (int) Math.round(65536 * (encoded <= 0.04045 ? encoded / 12.92 : Math.pow((encoded + 0.055) / 1.055, 2.4)));
        }
        for (int value = 0; value <= 4096; value++) {
            double linear = value / 4096.0;
            ENCODED[value] = (byte) Math.round(255 * (linear <= 0.0031308 ? linear * 12.92 : 1.055 * Math.pow(linear, 1 / 2.4) - 0.055));
        }
    }

    // Averages light instead of encoded values, so high-contrast images keep their brightness.
    private static void colorFilter(ByteBuffer pixels, int w, int h, ByteBuffer result, int dx, int dy) {
        long samples = (long) dx * dy;
        for (int y = 0; y < h; y += dy) {
            for (int x = 0; x < w; x += dx) {
                long red = 0, green = 0, blue = 0, alpha = samples / 2;
                for (int row = y; row < y + dy; row++) {
                    int start = (row * w + x) * 4;
                    for (int offset = start; offset < start + dx * 4; offset += 4) {
                        red += LINEAR[pixels.get(offset) & 255];
                        green += LINEAR[pixels.get(offset + 1) & 255];
                        blue += LINEAR[pixels.get(offset + 2) & 255];
                        alpha += pixels.get(offset + 3) & 255;
                    }
                }
                result.put(encode(red, samples)).put(encode(green, samples)).put(encode(blue, samples)).put((byte) (alpha / samples));
            }
        }
        result.flip();
    }

    private static byte encode(long sum, long samples) {
        return ENCODED[(int) ((sum / samples + 8) >> 4)];
    }

    static void boxFilter(ByteBuffer pixels, int w, int h, ByteBuffer result, int width, int height, boolean color) {
        int dx = w / width, dy = h / height;
        if (color) {
            colorFilter(pixels, w, h, result, dx, dy);
            return;
        }
        int samples = dx * dy;
        result.order(pixels.order());
        for (int y = 0; y < h; y += dy) {
            for (int x = 0; x < w; x += dx) {
                long c0 = samples / 2, c1 = c0, c2 = c0, c3 = c0;
                for (int row = y; row < y + dy; row++) {
                    int start = (row * w + x) * 4;
                    for (int offset = start; offset < start + dx * 4; offset += 4) {
                        int texel = pixels.getInt(offset);
                        c0 += texel & 255;
                        c1 += texel >>> 8 & 255;
                        c2 += texel >>> 16 & 255;
                        c3 += texel >>> 24;
                    }
                }
                result.putInt((int) (c0 / samples | c1 / samples << 8 | c2 / samples << 16 | c3 / samples << 24));
            }
        }
        result.flip();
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

    static GltfUploadedTexture upload(Decoded decoded, GltfSampler sampler) throws IOException {
        try (var upload = new GltfTextureUpload(decoded, sampler)) {
            upload.step(Long.MAX_VALUE);
            return upload.finish();
        }
    }
}
