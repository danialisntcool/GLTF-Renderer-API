package me.danialisntcool.gltfapi.api.client;

import net.minecraft.resources.ResourceLocation;

public record GltfReloadResult(ResourceLocation model, boolean successful, String message) {
}