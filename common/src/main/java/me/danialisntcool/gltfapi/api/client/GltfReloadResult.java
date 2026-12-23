package me.danialisntcool.gltfapi.api.client;

import net.minecraft.resources.ResourceLocation;

// After a failure the previous valid model stays in use and the message says why.
public record GltfReloadResult(ResourceLocation model, boolean successful, String message) {
}