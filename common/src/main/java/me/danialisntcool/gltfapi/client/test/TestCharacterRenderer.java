package me.danialisntcool.gltfapi.client.test;

import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import me.danialisntcool.gltfapi.api.client.GltfAnimationController;
import me.danialisntcool.gltfapi.api.client.GltfAnimationPose;
import me.danialisntcool.gltfapi.api.client.GltfApi;
import me.danialisntcool.gltfapi.api.client.GltfModelHandle;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.api.client.render.GltfEntityRenderer;
import me.danialisntcool.gltfapi.test.TestCharacter;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Map;
import java.util.WeakHashMap;

import static me.danialisntcool.gltfapi.api.client.GltfAnimationController.Playback.LOOP;
import static me.danialisntcool.gltfapi.api.client.GltfAnimationController.Playback.ONCE;

public final class TestCharacterRenderer extends GltfEntityRenderer<TestCharacter> {
    private static final ResourceLocation MODEL_LOCATION = ResourceLocation.fromNamespaceAndPath(
            GltfRendererApi.MOD_ID, "models/gltf/test_character/scene.gltf");
    private static final ResourceLocation TEXTURE_LOCATION = ResourceLocation.fromNamespaceAndPath(
            GltfRendererApi.MOD_ID,
            "models/gltf/test_character/textures/mini_simple_material_secondary_basecolor.png");
    private static final GltfModelHandle MODEL = GltfApi.model(MODEL_LOCATION);

    private final Map<TestCharacter, Motion> motions = new WeakHashMap<>();
    private Map<String, GltfAnimationClip> clips = Map.of();

    public TestCharacterRenderer(EntityRendererProvider.Context context) {
        super(context, MODEL);
        shadowRadius = 0.45F;
    }

    @Override
    protected GltfRenderOptions renderOptions(TestCharacter entity, float yaw, float partialTick) {
        var loaded = MODEL.animationClips();
        if (loaded != clips) {
            motions.clear();
            clips = loaded;
        }
        GltfAnimationPose pose = loaded.containsKey(entity.currentAnimation())
                ? motions.computeIfAbsent(entity, ignored -> new Motion(loaded)).pose(entity, partialTick)
                : GltfAnimationPose.EMPTY;
        return new GltfRenderOptions(new Vector3f(), new Quaternionf().rotateY((float) Math.toRadians(-yaw)),
                new Vector3f(1.2F), pose);
    }

    private static final class Motion {
        private final GltfAnimationController controller;
        private int lastTick = -1;

        Motion(Map<String, GltfAnimationClip> clips) {
            controller = new GltfAnimationController(clips);
            var body = controller.layer("body");
            for (String clip : clips.keySet()) {
                body.state(clip, clip, clip.equals("Jump") || clip.equals("Loose") ? ONCE : LOOP);
            }
        }

        GltfAnimationPose pose(TestCharacter entity, float partialTick) {
            var body = controller.layer("body");
            String next = entity.currentAnimation();
            double age = entity.animationTime(0);
            if (lastTick < 0 || entity.tickCount < lastTick) {
                body.play(next);
                controller.advance(age);
            } else if (lastTick != entity.tickCount) {
                double elapsed = (entity.tickCount - lastTick) / 20.0;
                if (!next.equals(body.currentState())) {
                    controller.advance(Math.max(0, elapsed - age));
                    body.play(next, 0.15);
                    elapsed = Math.min(elapsed, age);
                }
                controller.advance(elapsed);
            }
            lastTick = entity.tickCount;
            return controller.pose(Math.max(0, partialTick) / 20.0);
        }
    }

    @Override
    public ResourceLocation getTextureLocation(TestCharacter entity) {
        return TEXTURE_LOCATION;
    }
}
