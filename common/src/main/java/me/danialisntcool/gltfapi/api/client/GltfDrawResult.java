package me.danialisntcool.gltfapi.api.client;

public enum GltfDrawResult {
    DRAWN,
    QUEUED,
    // Outside the view, too far away or behind terrain. Do not draw a placeholder for it.
    CULLED,
    NOT_LOADED;

    public boolean visible() {
        return this == DRAWN || this == QUEUED;
    }
}
