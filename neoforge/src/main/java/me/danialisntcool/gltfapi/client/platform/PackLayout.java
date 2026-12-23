package me.danialisntcool.gltfapi.client.platform;

import com.mojang.blaze3d.vertex.VertexFormat;

// Iris fills its own entity layout while the ordinary vertex methods run.
public final class PackLayout {
    public static final int STRIDE = 56;

    private PackLayout() {
    }

    public static boolean matches(VertexFormat format) {
        return false;
    }
}
