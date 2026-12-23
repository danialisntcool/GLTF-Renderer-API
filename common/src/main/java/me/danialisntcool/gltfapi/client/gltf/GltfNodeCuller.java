package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import org.joml.Matrix4f;

final class GltfNodeCuller {
    enum Coverage { OUTSIDE, PARTIAL, INSIDE }

    private final Matrix4f local = new Matrix4f();
    private final Matrix4f clip = new Matrix4f();
    private final Matrix4f view = new Matrix4f();

    Matrix4f modelView(Matrix4f pose) {
        return RenderSystem.getModelViewMatrix().mul(pose, view);
    }

    Coverage begin(GltfModel model, GltfRenderState state, Matrix4f modelView) {
        if (!GltfClientConfig.NODE_CULLING.get() || GltfRenderer.drawsGui()
                || GltfShaderPackCompat.isRenderingShadowPass() || GltfMaterialRenderers.find(model.location()) != null) {
            return Coverage.INSIDE;
        }
        // A single skinned mesh has no separate parts, and bounding every pose would cost more than it saves.
        if (state.bounds == null && model.primitives().size() == 1 && model.primitives().get(0).skinIndex() >= 0) return Coverage.INSIDE;
        clip.set(RenderSystem.getProjectionMatrix()).mul(modelView);
        Coverage result = test(clip, state.box(model));
        if (result == Coverage.OUTSIDE) GltfRenderMetrics.culled();
        return result;
    }

    Coverage world(GltfModel model, GltfRenderState state, Matrix4f modelView) {
        return test(RenderSystem.getProjectionMatrix().mul(modelView, clip), state.box(model));
    }

    void copy(GltfNodeCuller other) {
        clip.set(other.clip);
    }

    static boolean enabled() {
        return GltfClientConfig.NODE_CULLING.get();
    }

    boolean visible(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f transform) {
        clip.mul(transform, local);
        boolean visible = test(local, state.primitiveBounds(model, primitive)) != Coverage.OUTSIDE;
        if (!visible) GltfRenderMetrics.nodeCulled();
        return visible;
    }

    static Coverage test(Matrix4f m, float[] box) {
        float cx = (box[0] + box[3]) * 0.5F, cy = (box[1] + box[4]) * 0.5F, cz = (box[2] + box[5]) * 0.5F;
        float ex = (box[3] - box[0]) * 0.5001F, ey = (box[4] - box[1]) * 0.5001F, ez = (box[5] - box[2]) * 0.5001F;
        boolean partial = false;
        for (int plane = 0; plane < 6; plane++) {
            float sign = (plane & 1) == 0 ? 1 : -1;
            float x, y, z, w;
            switch (plane >> 1) {
                case 0 -> { x = m.m00(); y = m.m10(); z = m.m20(); w = m.m30(); }
                case 1 -> { x = m.m01(); y = m.m11(); z = m.m21(); w = m.m31(); }
                default -> { x = m.m02(); y = m.m12(); z = m.m22(); w = m.m32(); }
            }
            x = m.m03() + sign * x;
            y = m.m13() + sign * y;
            z = m.m23() + sign * z;
            w = m.m33() + sign * w;
            float distance = x * cx + y * cy + z * cz + w;
            float radius = Math.abs(x) * ex + Math.abs(y) * ey + Math.abs(z) * ez;
            if (distance + radius < 0) return Coverage.OUTSIDE;
            if (distance - radius < 0) partial = true;
        }
        return partial ? Coverage.PARTIAL : Coverage.INSIDE;
    }
}
