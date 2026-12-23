package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.blaze3d.platform.Lighting;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.api.client.GltfRenderRequest;
import me.danialisntcool.gltfapi.client.platform.Platform;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.util.List;

// The camera rotation can be part of the pose or of the model-view matrix, where vanilla keeps it since 1.20.5.
final class GltfCameraSmoke {
    private static final String COAT = "{\"pbrMetallicRoughness\":{\"metallicFactor\":0,\"roughnessFactor\":0.4,\"baseColorFactor\":[0.8,0.3,0.1,1]}%s}";

    private GltfCameraSmoke() {
    }

    static void verify() throws Exception {
        try (var h = new GltfRenderHarness(128)) {
            var plain = new GltfFixture();
            plain.sphere(plain.material(COAT.formatted("")), 1, 16).write(h.pack, "plain.gltf");
            var layered = new GltfFixture();
            layered.sphere(layered.material(COAT.formatted(",\"extensions\":{\"KHR_materials_clearcoat\":{\"clearcoatFactor\":1}}")), 1, 16).write(h.pack, "layered.gltf");
            h.reload();
            for (float yaw : new float[]{0.4F, 2.1F, -1.3F}) {
                Matrix4f view = new Matrix4f().rotateX(0.5F).rotateY(yaw);
                Matrix4f place = new Matrix4f(view).invert().translate(0.2F, 0.1F, -4);
                for (String name : List.of("plain.gltf", "layered.gltf")) for (int path = 0; path < 4; path++) {
                    try (NativeImage inPose = draw(h, name, new Matrix4f(view).mul(place), view, false, path);
                         NativeImage inMatrix = draw(h, name, place, view, true, path)) {
                        double difference = GltfRenderHarness.difference(inPose, inMatrix);
                        if (difference > 0.35) throw new IllegalStateException(name + " path " + path + " depends on where the camera is stored: " + difference);
                    }
                }
            }
            h.checkErrors("camera");
        }
        System.out.println("Camera rotation gives the same picture in the pose and in the model-view matrix");
    }

    private static NativeImage draw(GltfRenderHarness h, String name, Matrix4f pose, Matrix4f view, boolean inMatrix, int path) {
        Platform.pushModelView();
        Matrix3f previous = Platform.replaceInverseView(null);
        try {
            if (inMatrix) {
                RenderSystem.getModelViewStack().mul(view);
                RenderSystem.applyModelViewMatrix();
                Lighting.setupLevel();
            } else {
                Platform.replaceInverseView(new Matrix3f(view).transpose());
                Platform.levelLights(view, false);
            }
            h.begin(0.1F, 0.1F, 0.1F);
            var context = h.context(pose, GltfRenderOptions.DEFAULT, GltfRenderMode.NATIVE);
            var model = GltfRenderHarness.model(name);
            if (path == 0) GltfApi.render(model, context);
            else if (path == 1) GltfApi.renderBatch(List.of(new GltfRenderRequest(model, context)));
            else if (path == 2) GltfApi.renderBuffered(model, context);
            else {
                GltfWorldQueue.begin(view, Vec3.ZERO);
                GltfApi.renderWorld(model, context);
                GltfWorldQueue.finish();
                GltfWorldQueue.reset();
            }
            h.buffers.endBatch();
            return h.image();
        } finally {
            Platform.restoreInverseView(previous);
            Platform.popModelView();
        }
    }
}
