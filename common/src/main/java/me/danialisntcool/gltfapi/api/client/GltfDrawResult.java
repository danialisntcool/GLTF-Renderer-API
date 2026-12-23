package me.danialisntcool.gltfapi.api.client;

public enum GltfDrawResult {
    DRAWN,
    QUEUED,
    CULLED,
    NOT_LOADED;

    public boolean visible() {
        return this == DRAWN || this == QUEUED;
    }
}
