package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.lwjgl.opengl.GL11;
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

    private static final class Functions {
        // LWJGL 3.3.1 lacks the KTX binding's 3.3.2 Configuration field.
        private static final SharedLibrary LIBRARY = Library.loadNative(ktxTexture2.class, "org.lwjgl.ktx",
                System.getProperty("org.lwjgl.ktx.libname", Platform.mapLibraryNameBundled("ktx")), true);
        private static final long CREATE = function("ktxTexture2_CreateFromMemory");
        private static final long NEEDS_TRANSCODING = function("ktxTexture2_NeedsTranscoding");
        private static final long TRANSCODE = function("ktxTexture2_TranscodeBasis");
        private static final long TRANSFER = function("ktxTexture2_GetOETF");
        private static final long UPLOAD = function("ktxTexture_GLUpload");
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
        long mipBytes = 0;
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
            mipBytes += (long) Math.max(1, width >> level) * Math.max(1, height >> level) * 4;
        }
        if (mipBytes > ModMetadata.MAX_DECODED_BUFFER_BYTES) {
            throw new IOException("KTX2 mip chain exceeds the decoded image size limit");
        }
    }

    static boolean hasIdentifier(byte[] bytes) {
        return bytes.length >= IDENTIFIER.length && java.util.Arrays.equals(
                bytes, 0, IDENTIFIER.length, IDENTIFIER, 0, IDENTIFIER.length);
    }

    boolean needsTranscoding() {
        return JNI.callPZ(texture.address(), Functions.NEEDS_TRANSCODING);
    }

    void transcode(int format) throws IOException {
        check(JNI.callPI(texture.address(), format, 0, Functions.TRANSCODE), "transcode");
    }

    boolean decodesSrgb() {
        return JNI.callPI(texture.address(), Functions.TRANSFER) == 2;
    }

    boolean hasMipmaps() {
        return texture.numLevels() > 1;
    }

    int upload2D() throws IOException {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var textureName = stack.ints(0);
            var target = stack.ints(0);
            var glError = stack.ints(0);
            int status = JNI.callPPPPI(texture.address(), MemoryUtil.memAddress(textureName),
                    MemoryUtil.memAddress(target), MemoryUtil.memAddress(glError), Functions.UPLOAD);
            int name = textureName.get(0);
            if (status != KTX.KTX_SUCCESS || target.get(0) != GL11.GL_TEXTURE_2D || name == 0) {
                if (name != 0) {
                    GL11.glDeleteTextures(name);
                }
                check(status, "upload");
                throw new IOException("glTF materials require a two-dimensional KTX2 texture");
            }
            return name;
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
