package me.danialisntcool.gltfapi.api.client;


/**
 * Model texture storage estimates. Pending storage is reserved in addition to resident images.
 * budgetBytes is the current streaming limit, including previews, or zero if streaming is disabled.
 */
public record GltfTextureStats(boolean streaming, int modelReferences, int uniqueTextures, int detailedTextures,
                               long residentBytes, long pendingBytes, long budgetBytes, long lastFrameUploadBytes,
                               long promotions, long evictions, long failedRequests) {
    public static final GltfTextureStats EMPTY = new GltfTextureStats(false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
}
