package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.client.platform.Platform;
import me.danialisntcool.gltfapi.client.platform.Vertices;
import me.danialisntcool.gltfapi.client.platform.MeshWriter;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.util.BitSet;

final class GltfDebugDraw {
    private static final int BONE = 0xFFE8EAED, SELECTED = 0xFFFFC857;
    private static GltfExtendedShader channelShader;
    private static boolean unavailable;

    private GltfDebugDraw() {
    }

    private static GltfExtendedShader channelShader() {
        if (channelShader == null && !unavailable) {
            try {
                channelShader = GltfShaders.createChannel(Minecraft.getInstance().getResourceManager());
            } catch (IOException | RuntimeException failure) {
                unavailable = true;
                LogUtils.getLogger().error("Could not load the glTF channel preview shader", failure);
            }
        }
        return channelShader;
    }

    static void clear() {
        if (channelShader != null) channelShader.close();
        channelShader = null;
        unavailable = false;
    }

    // Channel 0 draws every triangle in the flat color.
    static boolean mesh(GltfModel model, GltfRenderOptions options, Matrix4f modelView, GltfChannel channel, GltfMaterial only,
                        int color, boolean wireframe) {
        GltfExtendedShader shader = channelShader();
        if (shader == null) return false;
        GltfRenderState state = model.renderState(options);
        int[] polygonMode = new int[2];
        GL11.glGetIntegerv(GL11.GL_POLYGON_MODE, polygonMode);
        try (GltfNativeState ignored = new GltfNativeState()) {
            Minecraft.getInstance().gameRenderer.lightTexture().turnOnLightLayer();
            Minecraft.getInstance().gameRenderer.overlayTexture().setupOverlayColor();
            RenderSystem.setShaderTexture(6, RenderSystem.getShaderTexture(1));
            if (wireframe) GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, GL11.GL_LINE);
            Matrix4f pose = new Matrix4f();
            for (GltfPrimitive primitive : model.primitives(options)) {
                if (!state.visibleNodes().get(primitive.nodeIndex())) continue;
                boolean shown = channel != null && (only == null || only.equals(primitive.material()));
                for (Matrix4f instance : primitive.instances()) {
                    // Moves the lines off the surface. A polygon offset grows with the slope and would show them through walls.
                    pose.scaling(wireframe ? 0.998F : 1).mul(modelView).mul(state.transforms()[primitive.nodeIndex()]).mul(instance);
                    GltfRenderer.configureNativeShader(primitive, LightTexture.FULL_BRIGHT, OverlayTexture.NO_OVERLAY, shader);
                    shader.getUniform("NormalMat").set(new Matrix3f(pose).invert().transpose());
                    shader.getUniform("Channel").set(shown ? channel.ordinal() : 0);
                    shader.getUniform("FlatColor").set((color >> 16 & 255) / 255F, (color >> 8 & 255) / 255F, (color & 255) / 255F, 1F);
                    RenderSystem.setShader(() -> shader);
                    RenderSystem.disableBlend();
                    RenderSystem.disableCull();
                    RenderSystem.depthMask(!wireframe);
                    primitive.vertexBuffer().drawWithShader(pose, RenderSystem.getProjectionMatrix(), shader, 1,
                            GltfPoseBuffer.upload(model, state, primitive));
                }
            }
        } finally {
            GL11.glPolygonMode(GL11.GL_FRONT_AND_BACK, polygonMode[0]);
        }
        return true;
    }

    static final class Lines implements AutoCloseable {
        private static final MeshWriter WRITER = new MeshWriter(4096);
        private final BufferBuilder builder = WRITER.begin(VertexFormat.Mode.LINES, DefaultVertexFormat.POSITION_COLOR_NORMAL);
        private final boolean depthTest;
        private final Vector3f from = new Vector3f(), to = new Vector3f(), direction = new Vector3f();
        private boolean empty = true;

        Lines(boolean depthTest) {
            this.depthTest = depthTest;
        }

        void add(Matrix4f pose, float x, float y, float z, float toX, float toY, float toZ, int color) {
            pose.transformPosition(x, y, z, from);
            pose.transformPosition(toX, toY, toZ, to);
            if (to.sub(from, direction).lengthSquared() < 1e-12F) return;
            direction.normalize();
            vertex(from, color);
            vertex(to, color);
            empty = false;
        }

        private void vertex(Vector3f position, int color) {
            Vertices.line(builder, position.x, position.y, position.z, color, direction.x, direction.y, direction.z);
        }

        void box(Matrix4f pose, float[] box, int color) {
            for (int axis = 0; axis < 3; axis++) {
                int second = (axis + 1) % 3, third = (axis + 2) % 3;
                for (int corner = 0; corner < 4; corner++) {
                    float[] a = new float[3], b = new float[3];
                    a[axis] = box[axis];
                    b[axis] = box[axis + 3];
                    a[second] = b[second] = box[second + (corner & 1) * 3];
                    a[third] = b[third] = box[third + (corner >> 1) * 3];
                    add(pose, a[0], a[1], a[2], b[0], b[1], b[2], color);
                }
            }
        }

        void skeleton(GltfModel model, GltfRenderState state, Matrix4f modelView, float size, int selected) {
            BitSet joints = model.jointNodes();
            BitSet shown = joints.isEmpty() ? state.visibleNodes() : joints;
            Vector3f origin = new Vector3f(), parentOrigin = new Vector3f();
            for (int node = shown.nextSetBit(0); node >= 0; node = shown.nextSetBit(node + 1)) {
                Matrix4f transform = state.transforms()[node];
                transform.getTranslation(origin);
                int parent = model.parent(node);
                if (parent >= 0 && shown.get(parent)) {
                    state.transforms()[parent].getTranslation(parentOrigin);
                    add(modelView, parentOrigin.x, parentOrigin.y, parentOrigin.z, origin.x, origin.y, origin.z, BONE);
                }
                axes(modelView, transform, node == selected ? size * 3 : size);
                if (node == selected) box(modelView, new float[]{origin.x - size, origin.y - size, origin.z - size,
                        origin.x + size, origin.y + size, origin.z + size}, SELECTED);
            }
            if (selected >= 0 && !shown.get(selected)) axes(modelView, state.transforms()[selected], size * 3);
        }

        void axes(Matrix4f modelView, Matrix4f transform, float size) {
            Vector3f origin = transform.getTranslation(new Vector3f()), axis = new Vector3f();
            for (int index = 0; index < 3; index++) {
                transform.getColumn(index, axis);
                if (axis.lengthSquared() < 1e-12F) continue;
                axis.normalize(size).add(origin);
                add(modelView, origin.x, origin.y, origin.z, axis.x, axis.y, axis.z,
                        index == 0 ? 0xFFE5736B : index == 1 ? 0xFF7BC47F : 0xFF6FA8FF);
            }
        }

        @Override
        public void close() {
            var built = WRITER.end();
            if (empty) {
                built.release();
                return;
            }
            Platform.pushModelView();
            float width = RenderSystem.getShaderLineWidth();
            try (GltfNativeState ignored = new GltfNativeState()) {
                Platform.resetModelView();
                RenderSystem.setShader(GameRenderer::getRendertypeLinesShader);
                RenderSystem.lineWidth(2);
                RenderSystem.disableCull();
                RenderSystem.enableBlend();
                RenderSystem.defaultBlendFunc();
                RenderSystem.depthMask(false);
                if (depthTest) {
                    RenderSystem.enableDepthTest();
                    RenderSystem.depthFunc(GL11.GL_LEQUAL);
                } else {
                    RenderSystem.disableDepthTest();
                }
                built.draw();
            } finally {
                RenderSystem.lineWidth(width);
                Platform.popModelView();
            }
        }
    }
}