package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfModelStatistics;
import me.danialisntcool.gltfapi.api.client.GltfNodeRotationOffsets;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Map;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import me.danialisntcool.gltfapi.generated.ModMetadata;

public final class GltfModel implements AutoCloseable {
    private final ResourceLocation location;
    private final List<GltfPrimitive> primitives;
    private final Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures;
    private final GltfModelStatistics statistics;
    private final List<GltfNode> nodes;
    private final int[] nodeOrder;
    private final List<GltfScene> scenes;
    private final BitSet[] sceneMembership;
    private final int defaultScene;
    private final List<GltfAnimation> animations;
    private final List<GltfSkin> skins;
    private final Map<String, GltfRenderState> staticRenderStates = new HashMap<>();
    private final Map<PoseKey, GltfRenderState> recentRenderStates = new LinkedHashMap<>(16, 0.75F, true);
    private final boolean hasBlendedPrimitives;
    private final boolean hasDeformation;

    public GltfModel(ResourceLocation location, List<GltfPrimitive> primitives,
                     Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures, List<GltfNode> nodes,
                     List<GltfScene> scenes, int defaultScene, List<GltfAnimation> animations,
                     List<GltfSkin> skins) {
        this(location, primitives, embeddedTextures, nodes, scenes, defaultScene, animations, skins,
                GltfNode.parentFirstOrder(nodes));
    }

    GltfModel(ResourceLocation location, List<GltfPrimitive> primitives,
              Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures, List<GltfNode> nodes,
              List<GltfScene> scenes, int defaultScene, List<GltfAnimation> animations,
              List<GltfSkin> skins, int[] nodeOrder) {
        this.location = location;
        this.primitives = List.copyOf(primitives);
        this.embeddedTextures = Map.copyOf(embeddedTextures);
        this.nodes = List.copyOf(nodes);
        this.nodeOrder = nodeOrder;
        this.scenes = List.copyOf(scenes);
        this.sceneMembership = new BitSet[scenes.size()];
        this.defaultScene = defaultScene;
        this.animations = List.copyOf(animations);
        this.skins = List.copyOf(skins);
        this.hasBlendedPrimitives = primitives.stream()
                .anyMatch(primitive -> primitive.material().alphaMode() == GltfMaterial.AlphaMode.BLEND);
        this.hasDeformation = primitives.stream()
                .anyMatch(primitive -> primitive.skinIndex() >= 0 || primitive.morphTargetCount() > 0);
        this.statistics = calculateStatistics();
    }

    public ResourceLocation location() {
        return location;
    }

    public List<GltfPrimitive> primitives() {
        return primitives;
    }

    public GltfModelStatistics statistics() {
        return statistics;
    }

    public boolean supportsIconCache(GltfRenderOptions options) {
        return options.animation() == null && options.nodeRotationOffsets().isEmpty()
                && !hasBlendedPrimitives && !hasDeformation
                && me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers.find(location) == null;
    }

    public GltfBounds renderBounds(GltfRenderOptions options) {
        GltfRenderState state = renderState(options.animation(), options.animationTimeSeconds(),
                options.scene(), options.nodeRotationOffsets());
        if (state.bounds == null) state.bounds = GltfPosedBounds.calculate(this, state);
        return state.bounds;
    }

    public List<String> animationNames() {
        return animations.stream().map(GltfAnimation::name).toList();
    }

    public List<String> sceneNames() {
        return scenes.stream().map(GltfScene::name).toList();
    }

    public List<String> nodeNames() {
        return nodes.stream().map(GltfNode::name).toList();
    }

    GltfRenderState renderState(String animationName, float animationTime, String sceneName,
                                GltfNodeRotationOffsets rotationOffsets) {
        if (animationName == null && rotationOffsets.isEmpty()) {
            GltfRenderState cached = staticRenderStates.get(sceneName);
            if (cached != null) {
                GltfRenderMetrics.poseHit();
                return cached;
            }
            GltfRenderState state = calculateRenderState(null, 0.0F, sceneName, rotationOffsets);
            staticRenderStates.put(sceneName, state);
            return state;
        }
        PoseKey key = new PoseKey(animationName, animationName == null ? 0 : Float.floatToIntBits(animationTime),
                sceneName, rotationOffsets.isEmpty() ? null : rotationOffsets,
                rotationOffsets.isEmpty() ? 0L : rotationOffsets.revision());
        GltfRenderState cached = recentRenderStates.get(key);
        if (cached != null) {
            GltfRenderMetrics.poseHit();
            return cached;
        }
        GltfRenderState state = calculateRenderState(animationName, animationTime, sceneName, rotationOffsets);
        recentRenderStates.put(key, state);
        while (recentRenderStates.size() > Math.max(1, ModMetadata.POSE_CACHE_ENTRIES)) {
            var iterator = recentRenderStates.keySet().iterator();
            iterator.next();
            iterator.remove();
        }
        return state;
    }

    private record PoseKey(String animation, int time, String scene,
                           GltfNodeRotationOffsets rotations, long revision) {
    }

    private GltfRenderState calculateRenderState(String animationName, float animationTime, String sceneName,
                                                 GltfNodeRotationOffsets rotationOffsets) {
        BitSet visible = sceneMembership(findScene(sceneName));
        GltfNode.NodePose[] poses = new GltfNode.NodePose[nodes.size()];
        for (int index = 0; index < nodes.size(); index++) {
            poses[index] = nodes.get(index).pose();
        }
        if (animationName != null) {
            GltfAnimation animation = animations.stream()
                    .filter(candidate -> candidate.name().equals(animationName))
                    .findFirst()
                    .orElseThrow(() -> new IllegalArgumentException(
                            "Unknown glTF animation '" + animationName + "' in " + location));
            animation.apply(animationTime, poses);
        }
        Matrix4f[] transforms = new Matrix4f[nodes.size()];
        Quaternionf rotationOffset = new Quaternionf();
        for (int index : nodeOrder) {
            GltfNode node = nodes.get(index);
            boolean hasOffset = rotationOffsets.resolve(index, node.name(), rotationOffset);
            Matrix4f local = node.localTransform(poses[index], hasOffset ? rotationOffset : null);
            transforms[index] = node.parent() < 0 ? local : new Matrix4f(transforms[node.parent()]).mul(local);
        }
        float[][] morphWeights = new float[poses.length][];
        for (int index = 0; index < poses.length; index++) {
            morphWeights[index] = poses[index].weights();
        }
        return new GltfRenderState(transforms, visible, morphWeights);
    }

    private int findScene(String sceneName) {
        int sceneIndex = defaultScene;
        if (sceneName != null) {
            sceneIndex = -1;
            for (int index = 0; index < scenes.size(); index++) {
                if (scenes.get(index).name().equals(sceneName)) {
                    sceneIndex = index;
                    break;
                }
            }
            if (sceneIndex < 0) {
                throw new IllegalArgumentException("Unknown glTF scene '" + sceneName + "' in " + location);
            }
        }
        return sceneIndex;
    }

    BitSet defaultSceneMembership() {
        return sceneMembership(defaultScene);
    }

    private BitSet sceneMembership(int sceneIndex) {
        BitSet visible = sceneMembership[sceneIndex];
        if (visible != null) {
            return visible;
        }
        visible = new BitSet(nodes.size());
        for (int root : scenes.get(sceneIndex).roots()) {
            visible.set(root);
        }
        for (int index : nodeOrder) {
            int parent = nodes.get(index).parent();
            if (parent >= 0 && visible.get(parent)) {
                visible.set(index);
            }
        }
        sceneMembership[sceneIndex] = visible;
        return visible;
    }

    float[] skinMatrices(GltfPrimitive primitive, GltfRenderState state) {
        float[] cached = state.cachedSkinMatrices(primitive);
        if (cached != null) {
            return cached;
        }
        GltfSkin skin = skins.get(primitive.skinIndex());
        Matrix4f inverseMeshTransform = new Matrix4f(state.transforms()[primitive.nodeIndex()]).invert();
        float[] result = new float[64 * 16];
        for (int matrixIndex = 0; matrixIndex < 64; matrixIndex++) {
            result[matrixIndex * 16] = 1.0F;
            result[matrixIndex * 16 + 5] = 1.0F;
            result[matrixIndex * 16 + 10] = 1.0F;
            result[matrixIndex * 16 + 15] = 1.0F;
        }
        for (int jointIndex = 0; jointIndex < skin.joints().length; jointIndex++) {
            Matrix4f matrix = new Matrix4f(inverseMeshTransform)
                    .mul(state.transforms()[skin.joints()[jointIndex]])
                    .mul(skin.inverseBindMatrices().get(jointIndex));
            matrix.get(result, jointIndex * 16);
        }
        state.cacheSkinMatrices(primitive, result);
        return result;
    }

    boolean hasBlendedPrimitives() {
        return hasBlendedPrimitives;
    }

    Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures() {
        return embeddedTextures;
    }

    void upload() {
        for (GltfPrimitive primitive : primitives) {
            primitive.upload();
        }
    }

    @Override
    public void close() {
        for (GltfPrimitive primitive : primitives) {
            primitive.close();
        }
        staticRenderStates.clear();
        recentRenderStates.clear();
    }

    private GltfModelStatistics calculateStatistics() {
        int vertices = 0;
        int triangles = 0;
        long gpuBytes = 0L;
        Vector3f minimum = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f maximum = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f transformed = new Vector3f();
        for (GltfPrimitive primitive : primitives) {
            float[] positions = primitive.positions();
            Matrix4f transform = primitive.transform();
            vertices += positions.length / 3;
            triangles += primitive.indices().length / 3;
            long vertexSize = primitive.morphTargetCount() > 0 ? 164L : primitive.skinIndex() >= 0 ? 68L : 36L;
            gpuBytes += (long) (primitive.positions().length / 3) * vertexSize
                    + (long) primitive.indices().length * Integer.BYTES;
            for (Matrix4f instance : primitive.instances()) {
                Matrix4f instanceTransform = new Matrix4f(transform).mul(instance);
                for (int offset = 0; offset < positions.length; offset += 3) {
                    instanceTransform.transformPosition(
                            positions[offset], positions[offset + 1], positions[offset + 2], transformed);
                    minimum.min(transformed);
                    maximum.max(transformed);
                }
            }
        }
        if (vertices == 0) {
            minimum.zero();
            maximum.zero();
        }
        return new GltfModelStatistics(primitives.size(), vertices, triangles, gpuBytes, minimum, maximum);
    }

}
