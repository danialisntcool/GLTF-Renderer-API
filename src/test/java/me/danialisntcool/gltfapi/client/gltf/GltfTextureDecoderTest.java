package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.generated.ModMetadata;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class GltfTextureDecoderTest {
    @Test
    void checksGpuAndDecodedSizeLimitsIndependently() {
        assertDoesNotThrow(() -> GltfTextureDecoder.validateDimensions(4096, 4096, 8192));
        var gpu = assertThrows(IOException.class,
                () -> GltfTextureDecoder.validateDimensions(8193, 128, 8192));
        assertTrue(gpu.getMessage().contains("GPU limit"));
        var memory = assertThrows(IOException.class,
                () -> GltfTextureDecoder.validateDimensions(12000, 12000, 16384));
        assertTrue(memory.getMessage().contains("decoded image size"));
    }

    @Test
    void boundsKtxInflatedMipBytesBeforeCallingNativeCode() {
        ByteBuffer header = ByteBuffer.allocate(130).order(ByteOrder.LITTLE_ENDIAN);
        header.put(HexFormat.of().parseHex("AB4B5458203230BB0D0A1A0A"));
        header.putInt(20, 4).putInt(24, 4).putInt(36, 1).putInt(40, 2);
        header.putLong(80, 128).putLong(88, 1).putLong(96, ModMetadata.MAX_DECODED_BUFFER_BYTES / 2L);
        header.putLong(104, 129).putLong(112, 1).putLong(120, ModMetadata.MAX_DECODED_BUFFER_BYTES / 2L + 1);
        var failure = assertThrows(IOException.class, () -> KtxImage.checkSize(header.array(), 16384));
        assertTrue(failure.getMessage().contains("decoded image size"));
    }
}
