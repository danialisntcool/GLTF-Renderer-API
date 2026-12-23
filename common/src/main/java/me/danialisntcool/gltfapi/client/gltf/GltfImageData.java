package me.danialisntcool.gltfapi.client.gltf;

import java.util.Arrays;

final class GltfImageData {
    private final byte[] bytes;
    private final boolean ktx2;
    private final int hash;

    GltfImageData(byte[] bytes, boolean ktx2) {
        this.bytes = bytes;
        this.ktx2 = ktx2;
        hash = 31 * Arrays.hashCode(bytes) + Boolean.hashCode(ktx2);
    }

    byte[] bytes() { return bytes; }
    boolean ktx2() { return ktx2; }

    @Override
    public int hashCode() { return hash; }

    @Override
    public boolean equals(Object other) {
        return this == other || other instanceof GltfImageData image && ktx2 == image.ktx2
                && hash == image.hash && Arrays.equals(bytes, image.bytes);
    }
}
