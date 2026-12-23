package me.danialisntcool.gltfapi.api.client;

public enum GltfRenderMode {
    AUTO,
    BUFFERED,
    NATIVE;

    public boolean usesBuffered(boolean shaderPackOrShadowPass, boolean optimizedRenderer) {
        return shaderPackOrShadowPass || this == BUFFERED || this == AUTO && optimizedRenderer;
    }
}
