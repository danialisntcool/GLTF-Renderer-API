package me.danialisntcool.gltfapi.client.gltf;

/** Dimensions and byte costs before allocating GL storage. Zero supplied levels means a generated RGBA chain. */
record GltfTextureLayout(int width, int height, int levels, int blockBytes, boolean resizable) {
    static GltfTextureLayout rgba(int width, int height) {
        return new GltfTextureLayout(width, height, 0, 0, true);
    }

    int width(int drop) { return Math.max(1, width >> drop); }
    int height(int drop) { return Math.max(1, height >> drop); }
    int edge(int drop) { return Math.max(width(drop), height(drop)); }

    int lastDrop() {
        return resizable ? 31 - Integer.numberOfLeadingZeros(edge(0)) : levels - 1;
    }

    int dropFor(int edge) {
        int drop = 0;
        while (drop < lastDrop() && edge(drop) > edge) drop++;
        return drop;
    }

    boolean generate(int drop) {
        return drop >= levels;
    }

    int blockBytes(int drop) {
        return generate(drop) ? 0 : blockBytes;
    }

    int levelCount(int drop, GltfSampler sampler) {
        if (!generate(drop)) return levels - drop;
        return sampler.usesMipmaps() ? 32 - Integer.numberOfLeadingZeros(edge(drop)) : 1;
    }

    long bytes(int drop, GltfSampler sampler) {
        int count = levelCount(drop, sampler);
        long result = 0;
        for (int i = 0; i < count; i++) {
            result += levelBytes(width(drop + i), height(drop + i), blockBytes(drop));
        }
        return result;
    }

    static long levelBytes(int w, int h, int blockBytes) {
        return blockBytes == 0 ? 4L * w * h : (long) blockBytes * ((w + 3) / 4) * ((h + 3) / 4);
    }
}
