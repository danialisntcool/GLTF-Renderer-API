package me.danialisntcool.gltfapi.api.client;


public record GltfTextureStats(boolean streaming, int modelReferences, int uniqueTextures, int detailedTextures,
                               long residentBytes, long pendingBytes, long budgetBytes, long lastFrameUploadBytes,
                               long promotions, long evictions, long failedRequests) {
    public static final GltfTextureStats EMPTY = new GltfTextureStats(false, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
}
