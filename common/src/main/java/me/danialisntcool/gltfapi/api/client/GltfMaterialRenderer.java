package me.danialisntcool.gltfapi.api.client;


@FunctionalInterface
public interface GltfMaterialRenderer {
    boolean render(GltfMaterialRenderContext context);
}
