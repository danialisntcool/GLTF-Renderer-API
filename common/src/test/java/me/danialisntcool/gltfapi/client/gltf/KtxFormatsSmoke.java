package me.danialisntcool.gltfapi.client.gltf;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class KtxFormatsSmoke {
    private static final int SIZE = 8;

    private KtxFormatsSmoke() {
    }

    static void run(GltfTextureDecoder.Limits limits) throws Exception {
        int[][] uncompressed = {{9, 1}, {15, 1}, {16, 2}, {22, 2}, {23, 3}, {29, 3}, {37, 4}, {43, 4}};
        for (int[] format : uncompressed) for (int edge : new int[]{SIZE, 4, 1}) check(limits, format[0], format[1], edge);
        if (GL.getCapabilities().GL_EXT_texture_compression_s3tc) for (int format : new int[]{131, 132, 133, 134}) block(limits, format);
        try {
            GltfTextureDecoder.decode(new GltfImageData(file(97, 8, 1, false, new byte[SIZE * SIZE * 8]), true), limits).close();
            throw new IllegalStateException("A half-float KTX2 file was accepted");
        } catch (IOException expected) {
            if (!expected.getMessage().contains("format 97 is not supported")) throw expected;
        }
        System.out.println("KTX2 files with one to four channels and BC1 upload without libktx, other formats are refused");
    }

    private static int texel(int x, int y, int channel) {
        return channel == 3 ? 200 : (x * 30 + y * 7 + channel * 60) & 255;
    }

    private static void check(GltfTextureDecoder.Limits limits, int format, int channels, int edge) throws Exception {
        byte[] pixels = new byte[SIZE * SIZE * channels];
        for (int y = 0; y < SIZE; y++) for (int x = 0; x < SIZE; x++) for (int channel = 0; channel < channels; channel++) {
            pixels[(y * SIZE + x) * channels + channel] = (byte) (edge == SIZE ? texel(x, y, channel) : 100 + channel);
        }
        boolean srgb = format == 15 || format == 22 || format == 29 || format == 43;
        try (var decoded = GltfTextureDecoder.decode(new GltfImageData(file(format, channels, channels, srgb, pixels), true), limits, edge, true);
             var texture = GltfTextureDecoder.upload(decoded, GltfSampler.DEFAULT)) {
            ByteBuffer read = MemoryUtil.memAlloc(edge * edge * 4);
            try {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture.getId());
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, read);
                for (int pixel = 0; pixel < edge * edge; pixel++) for (int channel = 0; channel < 4; channel++) {
                    int expected = channel >= channels ? channel == 3 ? 255 : 0 : edge == SIZE ? texel(pixel % SIZE, pixel / SIZE, channel) : 100 + channel;
                    int actual = read.get(pixel * 4 + channel) & 255;
                    if (Math.abs(actual - expected) > 2) throw new IllegalStateException("Format " + format + " at " + edge + " pixels, channel " + channel + ": " + actual + " instead of " + expected);
                }
            } finally {
                MemoryUtil.memFree(read);
            }
            if (decoded.srgb() != srgb) throw new IllegalStateException("Format " + format + " lost its colour space");
            if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new IllegalStateException("GL error for format " + format);
        }
    }

    private static void block(GltfTextureDecoder.Limits limits, int format) throws Exception {
        byte[] blocks = new byte[4 * 8];
        for (int index = 0; index < 4; index++) {
            blocks[index * 8 + 1] = (byte) 0xF8;
            blocks[index * 8 + 3] = (byte) 0x07;
        }
        try (var decoded = GltfTextureDecoder.decode(new GltfImageData(file(format, 8, 0, format == 132 || format == 134, blocks), true), limits, SIZE, true);
             var texture = GltfTextureDecoder.upload(decoded, GltfSampler.DEFAULT)) {
            ByteBuffer read = MemoryUtil.memAlloc(SIZE * SIZE * 4);
            try {
                GL11.glBindTexture(GL11.GL_TEXTURE_2D, texture.getId());
                GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, read);
                if ((read.get(0) & 255) < 250 || read.get(1) != 0 || read.get(3) != -1) throw new IllegalStateException("BC1 format " + format + " has the wrong colour");
            } finally {
                MemoryUtil.memFree(read);
            }
            if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new IllegalStateException("GL error for format " + format);
        }
    }

    // One mip level without supercompression. Zero channels mean BC1 blocks.
    private static byte[] file(int format, int texelBytes, int channels, boolean srgb, byte[] data) {
        int samples = Math.max(1, channels), descriptor = 4 + 24 + 16 * samples, start = 104 + descriptor + 7 & ~7;
        ByteBuffer file = ByteBuffer.allocate(start + data.length).order(ByteOrder.LITTLE_ENDIAN);
        file.put(new byte[]{(byte) 0xAB, 'K', 'T', 'X', ' ', '2', '0', (byte) 0xBB, '\r', '\n', 0x1A, '\n'});
        file.putInt(format).putInt(format == 97 ? 2 : 1).putInt(SIZE).putInt(SIZE).putInt(0).putInt(0).putInt(1).putInt(1).putInt(0);
        file.putInt(104).putInt(descriptor).putInt(0).putInt(0).putLong(0).putLong(0);
        file.putLong(start).putLong(data.length).putLong(data.length);
        file.putInt(descriptor).putInt(0).putInt(2 | 24 + 16 * samples << 16);
        file.putInt((channels == 0 ? 128 : 1) | 1 << 8 | (srgb ? 2 : 1) << 16).putInt(channels == 0 ? 0x0303 : 0).putInt(texelBytes).putInt(0);
        for (int sample = 0; sample < samples; sample++) {
            int id = sample == 3 ? 15 : sample;
            file.putInt(sample * 8 | (channels == 0 ? 63 : 7) << 16 | id << 24).putInt(0).putInt(0).putInt(channels == 0 ? -1 : 255);
        }
        file.position(start);
        file.put(data);
        return file.array();
    }
}
