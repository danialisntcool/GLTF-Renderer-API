package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.DrawType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import me.danialisntcool.gltfapi.client.render.GltfVertexFormats;
import net.minecraft.client.renderer.RenderType;

import java.util.ArrayDeque;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.Collections;

final class GltfBufferedPbrTypes {
    private record Key(GltfMaterial material, boolean extended) {}

    private static final Map<Key, RenderType> TYPES = Collections.synchronizedMap(
            new LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Key, RenderType> eldest) {
                    return size() > 512;
                }
            });

    private GltfBufferedPbrTypes() {
    }

    static RenderType get(GltfPrimitive primitive) {
        return TYPES.computeIfAbsent(new Key(primitive.material(), primitive.extended()),
                key -> create(key.material, key.extended));
    }

    static void clear() {
        TYPES.clear();
    }

    private static RenderType create(GltfMaterial material, boolean extended) {
        Bindings bindings = new Bindings(material, extended);
        return new DrawType(extended ? "gltf_buffered_layers" : "gltf_buffered_pbr",
                extended ? GltfVertexFormats.BUFFERED_EXTENDED : GltfVertexFormats.BUFFERED_PBR,
                VertexFormat.Mode.TRIANGLES, 1536, false, bindings::setup, bindings::clear) {
            @Override
            protected void submit(Runnable draw) {
                int timing = GltfGpuTiming.begin();
                try {
                    setupRenderState();
                    try {
                        draw.run();
                        GltfRenderMetrics.draw(1);
                    } finally {
                        clearRenderState();
                    }
                } finally {
                    GltfGpuTiming.end(timing);
                }
            }
        };
    }

    private static final class Bindings {
        private final GltfMaterial material;
        private final boolean extended;
        private final ArrayDeque<GltfNativeState> states = new ArrayDeque<>();

        private Bindings(GltfMaterial material, boolean extended) {
            this.material = material;
            this.extended = extended;
        }

        private void setup() {
            GltfNativeState state = GltfNativeState.forModels();
            states.push(state);
            try {
                GltfNativeState.useWorldLight();
                var shader = material.layered() ? GltfShaders.extendedBufferedModelShader()
                        : extended ? GltfShaders.surfaceBufferedModelShader() : GltfShaders.bufferedModelShader();
                RenderSystem.setShader(() -> shader);
                GltfRenderer.bindMaterialTextures(material);
                RenderSystem.enableDepthTest();
                if (material.doubleSided()) RenderSystem.disableCull(); else RenderSystem.enableCull();
                GltfRenderer.applyMaterialUniforms(shader, material);
            } catch (RuntimeException | LinkageError exception) {
                clear();
                throw exception;
            }
        }

        private void clear() {
            states.pop().close();
        }
    }
}
