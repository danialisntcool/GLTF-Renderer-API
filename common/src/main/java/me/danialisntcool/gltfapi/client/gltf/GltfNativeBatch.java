package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;


public final class GltfNativeBatch implements AutoCloseable {
    private static final int MIRRORED = 1;
    private static final int DISSOLVING = 2;
    private static final int KINDS = 4;
    private static final Matrix4f IDENTITY = new Matrix4f();
    private final GltfInstances instances = new GltfInstances(KINDS);
    private final Runnable beforeFlush;
    private final Matrix4f basePose = new Matrix4f();
    private final Matrix4f pose = new Matrix4f();
    private final Matrix4f nodeLocal = new Matrix4f();
    private final GltfNodeCuller culler = new GltfNodeCuller();
    private boolean fullLight;

    public GltfNativeBatch() {
        this(() -> {});
    }

    GltfNativeBatch(Runnable beforeFlush) {
        this.beforeFlush = beforeFlush;
    }

    boolean isEmpty() {
        return instances.isEmpty();
    }

    public void add(GltfModel model, Matrix4f transform, int light, int overlay, GltfRenderOptions options) {
        submit(model, transform, light, overlay, options);
    }

    public boolean submit(GltfModel model, Matrix4f transform, int light, int overlay, GltfRenderOptions options) {
        GltfRenderState state = model.renderState(options);
        Matrix4f modelView = culler.modelView(transform);
        var coverage = culler.begin(model, state, modelView);
        if (coverage == GltfNodeCuller.Coverage.OUTSIDE) return false;
        if (GltfInspection.recording()) GltfInspection.record(model, options, modelView, GltfRenderer.decision(coverage));
        add(model, state, modelView, light, overlay, options, coverage);
        return true;
    }

    boolean addWorld(GltfModel model, GltfRenderState state, Matrix4f modelView, int light, int overlay,
                     GltfRenderOptions options, GltfNodeCuller worldCuller, GltfNodeCuller.Coverage coverage) {
        if (coverage == GltfNodeCuller.Coverage.PARTIAL && GltfNodeCuller.enabled()) culler.copy(worldCuller);
        else coverage = GltfNodeCuller.Coverage.INSIDE;
        add(model, state, modelView, light, overlay, options, coverage);
        return true;
    }

    private void add(GltfModel model, GltfRenderState state, Matrix4f modelView, int light, int overlay,
                     GltfRenderOptions options, GltfNodeCuller.Coverage coverage) {
        boolean partial = coverage == GltfNodeCuller.Coverage.PARTIAL;
        float dissolve = options.dissolve();
        boolean transmits = model.hasTransmission(options) && GltfTransmission.usesScene();
        var streaming = GltfModelManager.getInstance().streaming();
        boolean gui = streaming != null && GltfRenderer.drawsGui();
        int tint = model.copyTint(options);
        for (GltfPrimitive primitive : model.untintedParts(options, state)) {
            if (!model.visible(primitive, state)) continue;
            if (streaming != null) streaming.request(model, state, primitive, modelView, gui);
            boolean transmit = transmits && GltfTransmission.deferrable(model, primitive);
            Matrix4f node = GltfModel.place(primitive, state);
            boolean mirroredNode = model.mirrored(primitive, state, node);
            basePose.set(modelView).mul(node);
            for (Matrix4f local : primitive.instances()) {
                pose.set(basePose).mul(local);
                if (partial && !culler.visible(model, state, primitive, node.mul(local, nodeLocal))) continue;
                if (primitive.material().blends(transmits)) {
                    node.mul(local, nodeLocal);
                    float distance = GltfRenderer.primitiveDistanceSquared(model, state, primitive, nodeLocal, modelView);
                    if (GltfBlendQueue.defer(model, state, primitive, modelView, nodeLocal, light, overlay, dissolve, distance)) continue;
                }
                if (transmit) GltfTransmission.add(model, state, primitive, modelView, pose, light, overlay,
                        mirroredNode ^ flips(primitive, local), dissolve);
                else add(model, state, primitive, pose, light, overlay, mirroredNode ^ flips(primitive, local), dissolve, tint);
            }
        }
    }

    static boolean flips(GltfPrimitive primitive, Matrix4f instance) {
        return primitive.skinIndex() < 0 && (instance.properties() & Matrix4f.PROPERTY_IDENTITY) == 0
                && instance.determinant3x3() < 0;
    }

    void add(GltfModel model, GltfRenderState state, GltfPrimitive primitive, Matrix4f pose, int light, int overlay,
             boolean mirrored, float dissolve, int tint) {
        GltfPrimitive mesh = primitive.deforms() ? primitive : primitive.materialOwner();
        int kind = (mirrored ? MIRRORED : 0) + (dissolve != 0 ? DISSOLVING : 0);
        while (!instances.add(kind, mesh, model, state, mesh, pose, light, overlay, dissolve, tint)) flush();
    }

    void flushFullLight() {
        fullLight = true;
        try {
            flush();
        } finally {
            fullLight = false;
        }
    }

    public void flush() {
        if (isEmpty()) return;
        RenderSystem.assertOnRenderThread();
        beforeFlush.run();
        try (GltfNativeState ignored = GltfNativeState.forModels()) {
            GltfNativeState.useWorldLight();
            if (fullLight) RenderSystem.setShaderTexture(2, GltfRenderer.WHITE_TEXTURE);
            int texture = instances.upload();
            try {
                for (int kind = 0; kind < KINDS; kind++) {
                    if (instances.isEmpty(kind)) continue;
                    boolean mirrored = (kind & MIRRORED) != 0, dissolving = (kind & DISSOLVING) != 0;
                    int face = mirrored ? GltfRenderer.flipFrontFace() : 0;
                    try {
                        instances.each(kind, (mesh, texel, copies) -> draw(mesh, texel, copies, texture, dissolving));
                    } finally {
                        if (mirrored) GL11.glFrontFace(face);
                    }
                }
            } finally {
                GltfInstanceBuffer.submitted(texture);
            }
        } finally {
            close();
        }
    }

    private void draw(GltfPrimitive mesh, int texel, int copies, int texture, boolean dissolving) {
        var shader = GltfRenderer.configureNativeShader(mesh, 0, 0, GltfRenderer.nativeShader(mesh, dissolving));
        RenderSystem.setShader(() -> shader);
        shader.getUniform("HasInstances").set(1);
        try {
            shader.getUniform("InstanceBase").set(texel);
            shader.getUniform("PoseBase").set(instances.poses());
            mesh.vertexBuffer().drawInstances(IDENTITY, RenderSystem.getProjectionMatrix(), shader, copies, texture);
        } finally {
            shader.getUniform("HasInstances").set(0);
        }
    }

    @Override
    public void close() {
        instances.clear();
    }
}
