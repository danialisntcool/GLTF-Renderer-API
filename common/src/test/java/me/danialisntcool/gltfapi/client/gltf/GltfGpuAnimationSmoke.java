package me.danialisntcool.gltfapi.client.gltf;

import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.*;
import org.lwjgl.system.MemoryStack;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

final class GltfGpuAnimationSmoke {
    static GltfModel rig() {
        List<GltfNode> nodes = new ArrayList<>();
        int[] joints = new int[256];
        var inverse = new ArrayList<Matrix4f>();
        for (int i = 0; i <= 256; i++) {
            nodes.add(new GltfNode("part" + i, -1, new int[0], i == 0 ? 0 : -1, i == 0 ? 0 : -1, null,
                    new Vector3f(), new Quaternionf(), new Vector3f(1), new float[i == 0 ? 32 : 0]));
            if (i != 0) {
                joints[i - 1] = i;
                inverse.add(new Matrix4f());
            }
        }
        float[][] delta = new float[32][9], normal = new float[32][9];
        for (int target = 0; target < 32; target++) {
            for (int corner = 0; corner < 3; corner++) {
                delta[target][corner * 3] = 1.25f / 32;
                normal[target][corner * 3 + 1] = 0.5f / 32;
            }
        }
        var material = new GltfMaterial(null, null, null, null, null, 1, 1, 1, 1, 1, 1, 1, 1, 0, 0, 0,
                GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false);
        float[] colors = new float[12];
        Arrays.fill(colors, 1);
        var primitive = new GltfPrimitive(new float[]{-1,-1,0, 1,-1,0, 0,1,0},
                new float[]{0,0,1, 0,0,1, 0,0,1}, new float[]{0,0, 1,0, 0,1}, new float[6], colors,
                new float[]{255,0,0,0, 255,0,0,0, 255,0,0,0}, new float[]{1,0,0,0, 1,0,0,0, 1,0,0,0},
                delta, normal, new int[]{2,0,1}, material, new Matrix4f(), 0, 0, List.of(new Matrix4f()));
        float[] values = new float[64];
        Arrays.fill(values, 0, 32, -1);
        Arrays.fill(values, 32, 64, 1);
        var clip = new GltfAnimation("Move", 1, List.of(
                new GltfAnimation.Channel(256, GltfAnimation.Path.TRANSLATION, 3, GltfAnimation.Interpolation.LINEAR,
                        new float[]{0, 1}, new float[]{-1.25f,0,0, 1.25f,0,0}),
                new GltfAnimation.Channel(0, GltfAnimation.Path.WEIGHTS, 32, GltfAnimation.Interpolation.LINEAR,
                        new float[]{0, 1}, values)));
        return new GltfModel(ResourceLocation.fromNamespaceAndPath("test", "large_rig"), List.of(primitive),
                Map.of(), nodes, List.of(new GltfScene("Scene", new int[]{0})), 0, List.of(clip),
                List.of(new GltfSkin("Rig", joints, inverse)));
    }

    static void verify(int program, int vao, MemoryStack stack) throws Exception {
        checkGl("static instancing");
        TestPlatform.noMods();
        try (var model = rig()) {
            model.upload();
            checkGl("animated mesh and morph texture upload");
            var primitive = model.primitives().get(0);
            var headers = new it.unimi.dsi.fastutil.floats.FloatArrayList();
            var palettes = new it.unimi.dsi.fastutil.floats.FloatArrayList();
            var left = model.renderState(me.danialisntcool.gltfapi.api.client.GltfRenderOptions.DEFAULT.withAnimation("Move", 0));
            var right = model.renderState(me.danialisntcool.gltfapi.api.client.GltfRenderOptions.DEFAULT.withAnimation("Move", 0.999f));
            float[] header = new float[32];
            GltfNativeBatch.pack(new Matrix4f().scale(0.2f), 0, 0, header, new Matrix3f());
            header[19] = GltfPoseBuffer.append(palettes, model, left, primitive);
            headers.addElements(0, header);
            header[28] = header[29] = 240;
            header[19] = GltfPoseBuffer.append(palettes, model, right, primitive);
            headers.addElements(32, header);
            GL30.glBindVertexArray(vao);
            GL20.glUseProgram(program);
            GL20.glVertexAttrib4f(GL20.glGetAttribLocation(program, "Joints"), 255, 0, 0, 0);
            GL20.glVertexAttrib4f(GL20.glGetAttribLocation(program, "Weights"), 1, 0, 0, 0);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "Sampler9"), 9);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "MorphCount"), 32);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "MorphStride"), 2);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "HasSkin"), 1);
            GL20.glUniform1i(GL20.glGetUniformLocation(program, "PoseBase"), 16);
            GL13.glActiveTexture(GL13.GL_TEXTURE9);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, primitive.morphTexture());
            GL13.glActiveTexture(GL13.GL_TEXTURE8);
            checkGl("animated attribute and sampler setup");
            int palette = GltfInstanceBuffer.upload(headers.elements(), 0, headers.size(), palettes.elements(), palettes.size());
            checkGl("instance palette upload");
            GL11.glBindTexture(GL31.GL_TEXTURE_BUFFER, palette);
            GL11.glClear(GL11.GL_COLOR_BUFFER_BIT);
            GL31.glDrawElementsInstanced(GL11.GL_TRIANGLES, 3, GL11.GL_UNSIGNED_INT, 0, 2);
            GltfInstanceBuffer.submitted(palette);
            var pixel = stack.mallocFloat(4);
            for (int x : new int[]{16, 32, 48}) {
                GL11.glReadPixels(x, 32, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, pixel);
                float expected = x == 16 ? 0.2f : x == 48 ? 0.8f : 0;
                check(Math.abs(pixel.get(0) - expected) < 0.001f, "Wrong animated pixel " + x + " = " + pixel.get(0));
            }
            checkGl("animated instancing");
            System.out.println("Two independent animated instances passed at 256 joints and 32 morph targets");
            if (GL.getCapabilities().OpenGL43) {
                check(GltfGpuDeformer.initialize(), "Compute shader initialization failed");
                verifyCompute(model, left, primitive, 36, stack);
                verifyCompute(model, right, primitive, 56, stack);
                System.out.println("Compute deformation matches CPU positions and normals for 36/56-byte entity layouts");
                verifyTangents(stack);
            } else System.out.println("Compute tests skipped on GL below 4.3");
        } finally {
            GltfGpuDeformer.clear();
        }
    }

    private static void verifyTangents(MemoryStack stack) {
        var normalMap = new GltfTextureInfo(ResourceLocation.fromNamespaceAndPath("test", "n"), 0, 0, 0, 1, 1, 0, GltfSampler.DEFAULT);
        var material = new GltfMaterial(null, null, normalMap, null, null, 1, 1, 1, 1, 0, 1, 1, 1, 0, 0, 0,
                GltfMaterial.AlphaMode.OPAQUE, 0.5f, false, false);
        float[] colors = new float[12];
        Arrays.fill(colors, 1);
        for (float mirror : new float[]{1, -1}) {
            var nodes = List.of(new GltfNode("mesh", -1, new int[0], 0, 0, null, new Vector3f(), new Quaternionf(), new Vector3f(1), new float[]{0.5f}),
                    new GltfNode("joint", -1, new int[0], -1, -1, null, new Vector3f(), new Quaternionf().rotateZ(0.6f).rotateX(0.4f),
                            new Vector3f(mirror, 1, 1), new float[0]));
            var primitive = new GltfPrimitive(new float[]{-1,-1,0, 1,-1,0, 0,1,0}, new float[]{0,0,1, 0,0,1, 0,0,1},
                    new float[]{0,1, 1,1, 0.5f,0}, new float[6], new float[][]{new float[6]},
                    new float[]{1,0,0,1, 0.8f,0.6f,0,1, 0,1,0,-1}, colors, new float[12], new float[]{1,0,0,0, 1,0,0,0, 1,0,0,0},
                    new float[][]{new float[9]}, new float[][]{new float[9]}, new float[][]{{0,1,0, 0,0,0.5f, -1,0,0}},
                    new int[]{2,0,1}, material, new Matrix4f(), 0, 0, List.of(new Matrix4f()));
            try (var model = new GltfModel(ResourceLocation.fromNamespaceAndPath("test", "tangents"), List.of(primitive), Map.of(),
                    nodes, List.of(new GltfScene("all", new int[]{0, 1})), 0, List.of(),
                    List.of(new GltfSkin("skin", new int[]{1}, List.of(new Matrix4f()))))) {
                model.upload();
                var state = model.renderState(me.danialisntcool.gltfapi.api.client.GltfRenderOptions.DEFAULT);
                verifyCompute(model, state, primitive, 56, stack);
            }
        }
        System.out.println("Compute tangents match CPU tangents with morphs and mirrored joints");
    }

    private static void verifyCompute(GltfModel model, GltfRenderState state, GltfPrimitive primitive, int stride,
                                      MemoryStack stack) {
        int buffer = GL15.glGenBuffers();
        int target = GL43.GL_SHADER_STORAGE_BUFFER;
        int sentinel = GL15.glGenBuffers();
        int active = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        int program = GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);
        try {
            ByteBuffer data = stack.calloc(3 * stride);
            for (int i = 0; i < 3; i++) {
                int index = primitive.indices()[i];
                data.putInt(i * stride + 12, 0x44332211);
                data.putFloat(i * stride + 16, primitive.compatibleUvs()[index * 2]);
                data.putFloat(i * stride + 20, primitive.compatibleUvs()[index * 2 + 1]);
                if (stride == 56) data.putShort(i * stride + 48, (short) 0x1234);
            }
            GL15.glBindBuffer(target, buffer);
            GL15.glBufferData(target, data, GL15.GL_DYNAMIC_DRAW);
            GL15.glBindBuffer(target, sentinel);
            GL15.glBufferData(target, 2048, GL15.GL_DYNAMIC_DRAW);
            GL30.glBindBufferRange(target, 1, sentinel, 256, 512);
            GltfGpuDeformer.dispatch(model, state, primitive, primitive.vertexBuffer(), buffer, stride);
            check(GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM) == program && GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE) == active
                    && GL11.glGetInteger(GL43.GL_SHADER_STORAGE_BUFFER_BINDING) == sentinel
                    && GL30.glGetIntegeri(GL43.GL_SHADER_STORAGE_BUFFER_BINDING, 1) == sentinel
                    && GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_START, 1) == 256
                    && GL32.glGetInteger64i(GL43.GL_SHADER_STORAGE_BUFFER_SIZE, 1) == 512, "Compute bindings leaked");
            GL42.glMemoryBarrier(GL42.GL_BUFFER_UPDATE_BARRIER_BIT);
            GL15.glBindBuffer(target, buffer);
            GL15.glGetBufferSubData(target, 0, data);
            var cpu = GltfRenderer.deformedGeometry(model, state, primitive);
            for (int i = 0; i < 3; i++) {
                int index = primitive.indices()[i];
                int offset = i * stride;
                for (int axis = 0; axis < 3; axis++) {
                    check(Math.abs(data.getFloat(offset + axis * 4) - cpu.positions()[index * 3 + axis]) < 0.00001f,
                            "Compute position mismatch");
                    check(Math.abs(data.get(offset + 32 + axis) / 127f - cpu.normals()[index * 3 + axis]) < 0.01f,
                            "Compute normal mismatch");
                }
                check(data.getInt(offset + 12) == 0x44332211, "Lost tint");
                if (stride == 56 && cpu.tangents() == null) check(data.getShort(offset + 48) == 0x1234 && data.get(offset + 50) == 127,
                        "Corrupt mid-UV or tangent");
                if (stride == 56 && cpu.tangents() != null) {
                    var expected = new Vector3f(cpu.tangents()[index * 4], cpu.tangents()[index * 4 + 1], cpu.tangents()[index * 4 + 2]).normalize();
                    for (int axis = 0; axis < 3; axis++) check(Math.abs(data.get(offset + 50 + axis) / 127f - expected.get(axis)) < 0.012f,
                            "Compute tangent mismatch");
                    check(data.get(offset + 53) == (cpu.tangents()[index * 4 + 3] < 0 ? -127 : 127), "Compute tangent handedness mismatch");
                    check(data.getShort(offset + 48) == 0x1234, "Tangent write corrupted the mid-UV");
                }
            }
            checkGl("compute deformation");
        } finally {
            GL30.glBindBufferBase(target, 1, 0);
            GL15.glBindBuffer(target, 0);
            GL15.glDeleteBuffers(sentinel);
            GL15.glDeleteBuffers(buffer);
        }
    }

    private static void checkGl(String stage) {
        int error = GL11.glGetError();
        if (error != GL11.GL_NO_ERROR) {
            throw new IllegalStateException("OpenGL error 0x" + Integer.toHexString(error) + " after " + stage
                    + " on " + GL11.glGetString(GL11.GL_RENDERER) + " (" + GL11.glGetString(GL11.GL_VERSION) + ")");
        }
    }

    private static void check(boolean valid, String message) {
        if (!valid) throw new IllegalStateException(message);
    }
}
