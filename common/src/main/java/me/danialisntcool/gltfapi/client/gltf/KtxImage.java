package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.lwjgl.opengl.ARBTextureCompressionBPTC;
import org.lwjgl.opengl.EXTTextureCompressionS3TC;
import org.lwjgl.opengl.EXTTextureSRGB;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL21;
import org.lwjgl.system.JNI;
import org.lwjgl.system.Library;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.system.Platform;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.util.ktx.KTX;
import org.lwjgl.util.ktx.ktxTexture2;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class KtxImage implements AutoCloseable {
    private static final byte[] IDENTIFIER = {(byte) 0xAB, 0x4B, 0x54, 0x58, 0x20, 0x32,
            0x30, (byte) 0xBB, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final int LEVEL_INDEX_OFFSET = 80;
    private static final int LEVEL_ENTRY_BYTES = 24;
    private static volatile boolean transcoderReady;

    private static final class Functions {
        // LWJGL 3.3.1 lacks the KTX binding's 3.3.2 Configuration field.
        private static final SharedLibrary LIBRARY = Library.loadNative(ktxTexture2.class, "org.lwjgl.ktx",
                System.getProperty("org.lwjgl.ktx.libname", Platform.mapLibraryNameBundled("ktx")), true);
        private static final long CREATE = function("ktxTexture2_CreateFromMemory");
        private static final long NEEDS_TRANSCODING = function("ktxTexture2_NeedsTranscoding");
        private static final long TRANSCODE = function("ktxTexture2_TranscodeBasis");
        private static final long TRANSFER = function("ktxTexture2_GetOETF");
        private static final long ERROR_STRING = function("ktxErrorString");

        private static long function(String name) {
            long address = LIBRARY.getFunctionAddress(name);
            if (address == 0) {
                throw new UnsatisfiedLinkError("Missing KTX function " + name);
            }
            return address;
        }
    }

    private final ktxTexture2 texture;
    private int transcodedFormat = -1;

    private KtxImage(ktxTexture2 texture) {
        this.texture = texture;
    }

    static KtxImage read(byte[] encoded, int maxDimension) throws IOException {
        checkSize(encoded, maxDimension);
        ByteBuffer data = MemoryUtil.memAlloc(encoded.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            data.put(encoded).flip();
            var result = stack.mallocPointer(1);
            check(JNI.callPPPI(MemoryUtil.memAddress(data), (long) data.remaining(),
                    KTX.KTX_TEXTURE_CREATE_LOAD_IMAGE_DATA_BIT, MemoryUtil.memAddress(result), Functions.CREATE),
                    "read");
            return new KtxImage(ktxTexture2.create(result.get(0)));
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    static void checkSize(byte[] encoded, int maxDimension) throws IOException {
        if (encoded.length < LEVEL_INDEX_OFFSET || !hasIdentifier(encoded)) {
            throw new IOException("Invalid KTX2 header");
        }
        ByteBuffer header = ByteBuffer.wrap(encoded).order(ByteOrder.LITTLE_ENDIAN);
        int width = header.getInt(20);
        int height = header.getInt(24);
        GltfTextureDecoder.validateDimensions(width, height, maxDimension);
        if (header.getInt(28) != 0 || header.getInt(32) != 0 || header.getInt(36) != 1) {
            throw new IOException("glTF materials require a two-dimensional KTX2 texture");
        }
        int levels = header.getInt(40);
        int maxLevels = 32 - Integer.numberOfLeadingZeros(Math.max(width, height));
        if (levels < 0 || levels > maxLevels) {
            throw new IOException("Invalid KTX2 mip level count");
        }
        levels = Math.max(1, levels);
        int imageIndexEnd = LEVEL_INDEX_OFFSET + levels * LEVEL_ENTRY_BYTES;
        if (encoded.length < imageIndexEnd) {
            throw new IOException("Incomplete KTX2 level index");
        }
        long decodedBytes = 0;
        for (int level = 0; level < levels; level++) {
            int entry = LEVEL_INDEX_OFFSET + level * LEVEL_ENTRY_BYTES;
            long offset = header.getLong(entry);
            long length = header.getLong(entry + 8);
            long decoded = header.getLong(entry + 16);
            if (offset < imageIndexEnd || length <= 0 || offset > encoded.length - length) {
                throw new IOException("Invalid KTX2 mip level range");
            }
            if (decoded < 0 || decoded > ModMetadata.MAX_DECODED_BUFFER_BYTES - decodedBytes) {
                throw new IOException("KTX2 levels exceed the decoded image size limit");
            }
            decodedBytes += decoded;
        }
    }

    static boolean hasIdentifier(byte[] bytes) {
        return bytes.length >= IDENTIFIER.length && java.util.Arrays.equals(
                bytes, 0, IDENTIFIER.length, IDENTIFIER, 0, IDENTIFIER.length);
    }

    boolean needsTranscoding() {
        return JNI.callPZ(texture.address(), Functions.NEEDS_TRANSCODING);
    }

    // The native transcoder builds its tables on first use without a lock of its own.
    void transcode(int format) throws IOException {
        if (transcoderReady) {
            transcodeNow(format);
            return;
        }
        synchronized (KtxImage.class) {
            transcodeNow(format);
            transcoderReady = true;
        }
    }

    private void transcodeNow(int format) throws IOException {
        check(JNI.callPI(texture.address(), format, 0, Functions.TRANSCODE), "transcode");
        transcodedFormat = format;
    }

    boolean decodesSrgb() {
        return JNI.callPI(texture.address(), Functions.TRANSFER) == 2;
    }

    int width() { return texture.baseWidth(); }
    int height() { return texture.baseHeight(); }
    int levels() { return texture.numLevels(); }
    long dataSize() { return texture.dataSize(); }

    // Channels of uncompressed 8-bit pixels, or 0 for blocks. The upload function of libktx covers more formats,
    // but it cannot find OpenGL inside a JVM on Linux and crashes the game.
    int channels() throws IOException {
        if (transcodedFormat >= 0) return transcodedFormat == KTX.KTX_TTF_RGBA32 ? 4 : 0;
        return switch (texture.vkFormat()) {
            case 9, 15 -> 1;
            case 16, 22 -> 2;
            case 23, 29 -> 3;
            case 37, 43 -> 4;
            case 131, 132, 133, 134, 137, 138, 145, 146 -> 0;
            default -> throw new IOException("KTX2 format " + texture.vkFormat()
                    + " is not supported. Use BasisU (ETC1S or UASTC), 8-bit channels, BC1, BC3 or BC7");
        };
    }

    int blockBytes() throws IOException {
        if (channels() > 0) return 0;
        return transcodedFormat < 0 && texture.vkFormat() <= 134 ? 8 : 16;
    }

    int internalFormat(boolean srgb) throws IOException {
        if (channels() > 0) return srgb ? GL21.GL_SRGB8_ALPHA8 : GL11.GL_RGBA8;
        int layout = transcodedFormat >= 0 ? transcodedFormat : switch (texture.vkFormat()) {
            case 131, 132 -> KTX.KTX_TTF_BC1_RGB;
            case 133, 134 -> -1;
            case 137, 138 -> KTX.KTX_TTF_BC3_RGBA;
            default -> KTX.KTX_TTF_BC7_RGBA;
        };
        return switch (layout) {
            case KTX.KTX_TTF_BC7_RGBA -> srgb ? ARBTextureCompressionBPTC.GL_COMPRESSED_SRGB_ALPHA_BPTC_UNORM_ARB
                    : ARBTextureCompressionBPTC.GL_COMPRESSED_RGBA_BPTC_UNORM_ARB;
            case KTX.KTX_TTF_BC3_RGBA -> srgb ? EXTTextureSRGB.GL_COMPRESSED_SRGB_ALPHA_S3TC_DXT5_EXT
                    : EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT5_EXT;
            case KTX.KTX_TTF_BC1_RGB -> srgb ? EXTTextureSRGB.GL_COMPRESSED_SRGB_S3TC_DXT1_EXT
                    : EXTTextureCompressionS3TC.GL_COMPRESSED_RGB_S3TC_DXT1_EXT;
            case -1 -> srgb ? EXTTextureSRGB.GL_COMPRESSED_SRGB_ALPHA_S3TC_DXT1_EXT
                    : EXTTextureCompressionS3TC.GL_COMPRESSED_RGBA_S3TC_DXT1_EXT;
            default -> throw new IllegalStateException("Unsupported BasisU transcode format");
        };
    }

    // Missing channels read as 0 and alpha as 1, as OpenGL defines it. The caller frees the result.
    ByteBuffer expanded(int level) throws IOException {
        int channels = channels(), pixels = Math.max(1, width() >> level) * Math.max(1, height() >> level);
        ByteBuffer source = level(level, (long) pixels * channels), result = MemoryUtil.memAlloc(pixels * 4);
        for (int pixel = 0; pixel < pixels; pixel++) {
            for (int channel = 0; channel < 4; channel++) {
                result.put(pixel * 4 + channel, channel < channels ? source.get(pixel * channels + channel) : channel == 3 ? (byte) -1 : 0);
            }
        }
        return result;
    }

    ByteBuffer level(int level, int blockBytes) throws IOException {
        return level(level, GltfTextureLayout.levelBytes(Math.max(1, width() >> level), Math.max(1, height() >> level), blockBytes));
    }

    private ByteBuffer level(int level, long size) throws IOException {
        if (texture.dataSize() <= 0 || texture.dataSize() > ModMetadata.MAX_DECODED_BUFFER_BYTES)
            throw new IOException("Invalid KTX2 output size");
        ByteBuffer data = texture.pData();
        if (data == null) throw new IOException("Missing KTX2 output");
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var offset = stack.mallocPointer(1);
            check(JNI.callPPI(texture.address(), level, 0, 0, MemoryUtil.memAddress(offset),
                    texture.vtbl().GetImageOffset()), "mip offset");
            long start = offset.get(0);
            if (start < 0 || start > data.remaining() - size) throw new IOException("Invalid KTX2 mip range");
            return data.slice((int) start, (int) size);
        }
    }

    @Override
    public void close() {
        JNI.callPV(texture.address(), texture.vtbl().Destroy());
    }

    private static void check(int status, String operation) throws IOException {
        if (status != KTX.KTX_SUCCESS) {
            String reason = MemoryUtil.memASCIISafe(JNI.callP(status, Functions.ERROR_STRING));
            throw new IOException("KTX2 " + operation + " failed: " + reason);
        }
    }
}
