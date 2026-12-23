package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceProvider;
import org.joml.Matrix4f;
import me.danialisntcool.gltfapi.api.client.GltfMaterialOverride;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL31;
import org.lwjgl.system.MemoryStack;

import java.util.List;

public final class GltfCachedGeometrySmoke {
    private static void verifySharedIndices(GltfPrimitive original, MemoryStack stack) throws Exception {
        original.upload();
        var transparent = original.withMaterial(GltfMaterialOverride.NONE.tint(1, 1, 1, 0.5f)
                .apply(original.material()), null);
        var sorted = transparent.sortedVertexBuffer(new int[]{1, 0, 2});
        var field = GltfGpuBuffer.class.getDeclaredField("indexBufferId");
        field.setAccessible(true);
        int previous = GL11.glGetInteger(GL31.GL_COPY_READ_BUFFER);
        try {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, field.getInt(sorted));
            var indices = stack.mallocInt(3);
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, indices);
            if (indices.get(0) != 1) throw new IllegalStateException("Transparent index order missing");
            if (original.vertexBuffer() != sorted) throw new IllegalStateException("Appearance duplicated GPU geometry");
            GL15.glGetBufferSubData(GL31.GL_COPY_READ_BUFFER, 0, indices);
            for (int i = 0; i < 3; i++) {
                if (indices.get(i) != original.indices()[i]) throw new IllegalStateException("Transparent order leaked");
            }
        } finally {
            GL15.glBindBuffer(GL31.GL_COPY_READ_BUFFER, previous);
        }
        System.out.println("Appearance GPU checks passed for tint isolation, shared buffers and restored triangle order");
    }

    private static void verifyAnimationCache(ShaderInstance shader) {
        try (var model = GltfGpuAnimationSmoke.rig()) {
            model.upload();
            var primitive = model.primitives().get(0);
            var first = model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Move", 0));
            var next = model.renderState(GltfRenderOptions.DEFAULT.withAnimation("Move", 0.75f));
            boolean compute = GL.getCapabilities().OpenGL43;
            Matrix4f pose = new Matrix4f().scale(0.2f);
            GltfShaderGeometryCache.draw(model, first, primitive, pose, 240, 0, shader);
            var before = GltfRenderMetrics.snapshot();
            GltfShaderGeometryCache.draw(model, first, primitive, pose, 240, 0, shader);
            if (GltfRenderMetrics.snapshot().minus(before).uploadedBytes() != 0)
                throw new IllegalStateException("Identical pose resubmitted animation data");
            GltfShaderGeometryCache.draw(model, next, primitive, pose, 240, 0, shader);
            if ((first.cachedDeformedGeometry(primitive) == null) != compute
                    || (next.cachedDeformedGeometry(primitive) == null) != compute
                    || GltfRenderMetrics.snapshot().minus(before).uploadedBytes() == 0 || GL11.glGetError() != 0)
                throw new IllegalStateException("Cache failed to update the animation via the expected path");
            before = GltfRenderMetrics.snapshot();
            GltfShaderGeometryCache.draw(model, first, primitive, pose, 100, 5, shader);
            GltfShaderGeometryCache.draw(model, next, primitive, pose, 100, 5, shader);
            if (compute && GltfRenderMetrics.snapshot().minus(before).uploadedBytes() != 0)
                throw new IllegalStateException("Two entities took turns in one output buffer");
            System.out.println("Animated shader cache passed with " + (compute ? "GPU compute" : "CPU fallback"));
        }
    }

    public static void verify(ResourceProvider resources, TextureTarget texture, TextureTarget canvas) throws Exception {
        TestPlatform.noMods();
        GltfMaterial material = new GltfMaterial(null, null, null, null, null,
                1, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0, GltfMaterial.AlphaMode.OPAQUE, 0.5F, false, false);
        float[] positions = {-0.3F, -0.3F, 0, 0.3F, -0.3F, 0, 0, 0.3F, 0};
        float[] normals = {0, 0, 1, 0, 0, 1, 0, 0, 1};
        GltfPrimitive primitive = new GltfPrimitive(positions, normals, new float[6], new float[6],
                new float[]{1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1}, null, null,
                new float[0][], new float[0][], new int[]{2, 0, 1}, material,
                new Matrix4f(), 0, -1, List.of(new Matrix4f()));
        GltfDeformedGeometry geometry = new GltfDeformedGeometry(positions, normals);
        try (ShaderInstance shader = new ShaderInstance(resources,
                ResourceLocation.fromNamespaceAndPath("gltf_renderer_api", "gltf_icon"), DefaultVertexFormat.NEW_ENTITY);
             MemoryStack stack = MemoryStack.stackPush()) {
            canvas.clear(false);
            canvas.bindWrite(true);
            RenderSystem.setShaderTexture(0, texture.getColorTextureId());
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            Matrix4f[] poses = GltfInstancingSmoke.crossfadeTransforms();
            var before = GltfRenderMetrics.snapshot();
            GltfShaderGeometryCache.draw(primitive, geometry, poses[0], 240, 0, shader);
            var first = GltfRenderMetrics.snapshot().minus(before);
            before = GltfRenderMetrics.snapshot();
            var copy = primitive.forNode(new Matrix4f(), 1, -1, List.of(new Matrix4f()));
            GltfShaderGeometryCache.draw(copy, geometry, poses[1], 240, 0, shader);
            var second = GltfRenderMetrics.snapshot().minus(before);
            if (first.uploadedBytes() <= 0 || second.uploadedBytes() != 0 || second.transformedVertices() != 0
                    || second.bufferReuses() != 1 || second.draws() != 1)
                throw new IllegalStateException("Cached geometry repeated CPU transformation or upload");
            var pixel = stack.mallocFloat(4);
            for (int x : new int[]{8, 24}) {
                GL11.glReadPixels(x, 7, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
                if (pixel.get(1) < 0.99F) throw new IllegalStateException("Cached geometry ignored its per-object GPU transform");
            }
            GltfMaterial tinted = GltfMaterialOverride.NONE.tint(1, 0.3f, 1, 1).apply(material);
            var view = primitive.withMaterial(tinted, null);
            before = GltfRenderMetrics.snapshot();
            GltfShaderGeometryCache.draw(view, geometry, poses[0], 240, 0, shader);
            if (GltfRenderMetrics.snapshot().minus(before).uploadedBytes() <= 0)
                throw new IllegalStateException("Changed vertex colors reused the original material template");
            before = GltfRenderMetrics.snapshot();
            GltfShaderGeometryCache.draw(copy, geometry, poses[1], 240, 0, shader);
            if (GltfRenderMetrics.snapshot().minus(before).uploadedBytes() != 0)
                throw new IllegalStateException("A tint evicted the unmodified shader geometry");
            verifySharedIndices(primitive, stack);
            verifyAnimationCache(shader);
            before = GltfRenderMetrics.snapshot();
            GltfShaderGeometryCache.draw(primitive, new GltfDeformedGeometry(positions.clone(), normals.clone()),
                    new Matrix4f(), 240, 0, shader);
            if (GltfRenderMetrics.snapshot().minus(before).uploadedBytes() <= 0)
                throw new IllegalStateException("Cached geometry did not invalidate a changed animation pose");
            before = GltfRenderMetrics.snapshot();
            GltfShaderGeometryCache.draw(primitive, geometry, new Matrix4f(), 120 | 200 << 16, 7 | 3 << 16, shader);
            if (GltfRenderMetrics.snapshot().minus(before).uploadedBytes() != 0)
                throw new IllegalStateException("Another light level stored the mesh again");
            var names = DefaultVertexFormat.NEW_ENTITY.getElementAttributeNames();
            var value = stack.mallocInt(4);
            for (String name : List.of("UV1", "UV2")) {
                org.lwjgl.opengl.GL30.glGetVertexAttribIiv(names.indexOf(name), org.lwjgl.opengl.GL20.GL_CURRENT_VERTEX_ATTRIB, value);
                boolean overlay = name.equals("UV1");
                if (value.get(0) != (overlay ? 7 : 120) || value.get(1) != (overlay ? 3 : 200))
                    throw new IllegalStateException(name + " did not reach the shader: " + value.get(0) + ", " + value.get(1));
            }
            if (GL11.glGetError() != GL11.GL_NO_ERROR) throw new IllegalStateException("Constant lighting GL error");
            System.out.println("Shader geometry cache GPU regression passed: no repeat upload/CPU transform, distinct GPU poses, animation and lighting invalidation");
        } finally {
            GltfShaderGeometryCache.clear();
            primitive.close();
        }
    }
}
