package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;

final class GltfPackBatch {
    private static final int FULL_LIGHT = 15728880;
    private static final GltfInstances INSTANCES = new GltfInstances(2);

    private GltfPackBatch() {
    }

    static boolean accepts(GltfPrimitive primitive) {
        return GltfPackProgram.available() && (!primitive.material().blends(false) || GltfShaderPackCompat.isRenderingShadowPass())
                && (primitive.morphTargetCount() == 0 || primitive.morphTexture() != 0) && GltfShaderGeometryCache.fits(primitive);
    }

    static void add(GltfPackProgram program, ShaderInstance shader, GltfModel model, GltfRenderState state, GltfPrimitive primitive,
                    Matrix4f pose, int light, int overlay, boolean mirrored, int tint) {
        while (!INSTANCES.add(mirrored ? 1 : 0, primitive.shaderVertexOwner(), model, state, primitive, pose,
                primitive.material().unlit() ? FULL_LIGHT : light, overlay, 0, tint)) flush(program, shader);
    }

    static void flush(GltfPackProgram program, ShaderInstance shader) {
        if (INSTANCES.isEmpty()) return;
        int texture = 0;
        try {
            texture = INSTANCES.upload();
            GltfGpuBuffer.bindState(RenderSystem.getModelViewMatrix(), RenderSystem.getProjectionMatrix(), shader);
            shader.apply();
            try {
                program.begin(texture);
                try {
                    for (int kind = 0; kind < 2; kind++) {
                        if (INSTANCES.isEmpty(kind)) continue;
                        int face = kind == 1 ? GltfRenderer.flipFrontFace() : 0;
                        try {
                            INSTANCES.each(kind, (mesh, texel, copies) -> {
                                program.select(mesh, texel, INSTANCES.poses());
                                GltfShaderGeometryCache.shared(mesh, shader).drawCopies(program.mode(), copies, GltfShaderPackCompat.captureEntityState());
                            });
                        } finally {
                            if (kind == 1) GL11.glFrontFace(face);
                        }
                    }
                } finally {
                    program.end();
                }
            } finally {
                shader.clear();
            }
        } finally {
            if (texture != 0) GltfInstanceBuffer.submitted(texture);
            INSTANCES.clear();
        }
    }
}
