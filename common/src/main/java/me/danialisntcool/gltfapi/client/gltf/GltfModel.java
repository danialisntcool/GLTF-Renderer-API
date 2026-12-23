package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import me.danialisntcool.gltfapi.api.client.GltfAnimationPose;
import me.danialisntcool.gltfapi.api.client.GltfModelStatistics;
import me.danialisntcool.gltfapi.api.client.GltfNodeRotationOffsets;
import me.danialisntcool.gltfapi.api.client.GltfBounds;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Optional;
import me.danialisntcool.gltfapi.api.client.GltfNodeOverrides;
import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import java.util.Map;
import java.util.BitSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import me.danialisntcool.gltfapi.generated.ModMetadata;

public final class GltfModel implements AutoCloseable {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final int MIN_POSES = 16;
    private static final int MAX_POSES = 1024;
    private static final int MAX_POSE_NODES = 65536;
    private static final float[] NO_WEIGHTS = {};
    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final byte JOINED = 1, SEPARATE = 2;
    private static final Matrix4f HIDDEN = new Matrix4f().zero();
    private final ResourceLocation location;
    private final Map<String, java.util.Set<String>> missingNames = new HashMap<>();
    private boolean requiresCpuDeformation;
    private final List<GltfPrimitive> primitives;
    private final GltfMaterialLibrary materials;
    private Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures;
    private final java.util.Set<ResourceLocation> textureLocations;
    private final GltfModelStatistics statistics;
    private final List<GltfNode> nodes;
    private final int[] nodeOrder;
    private final Matrix4f[] restTransforms;
    private final List<GltfScene> scenes;
    private final BitSet[] sceneMembership;
    private final int defaultScene;
    private final List<GltfAnimation> animations;
    private final List<String> animationNames;
    private final Map<String, GltfAnimation> animationsByName = new HashMap<>();
    private final int poseLimit;
    private GltfPoseWorkspace workspace;
    private GltfRenderOptions lastOptions;
    private long lastRevision;
    private GltfRenderState lastState;
    private Map<String, GltfAnimationClip> animationClips;
    private GltfAnimationMixer mixer;
    private final List<String> sceneNames;
    private final List<String> nodeNames;
    private final Map<String, Integer> nodesByName = new HashMap<>();
    private final List<GltfSkin> skins;
    private final Map<String, GltfRenderState> staticRenderStates = new HashMap<>();
    private final Map<PoseKey, GltfRenderState> recentRenderStates = new LinkedHashMap<>(16, 0.75F, true);
    private final boolean hasBlendedPrimitives;
    private final boolean hasTransmission;
    private final boolean hasDeformation;
    private BitSet jointNodes;
    private List<GltfPrimitive> parts;
    private List<GltfPartMerger.Joints> partJoints = List.of();
    private final BitSet movable = new BitSet();
    private final BitSet edited = new BitSet();
    private long editedFrame = -1;
    private Thread owner;
    private final List<String> lostImages = new java.util.ArrayList<>();

    public GltfModel(ResourceLocation location, List<GltfPrimitive> primitives,
                     Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures, List<GltfNode> nodes,
                     List<GltfScene> scenes, int defaultScene, List<GltfAnimation> animations,
                     List<GltfSkin> skins) {
        this(location, primitives, embeddedTextures, nodes, scenes, defaultScene, animations, skins,
                GltfNode.parentFirstOrder(nodes), null, new GltfMaterialLibrary(List.of(), List.of(), Map.of(), Map.of()));
    }

    GltfModel(ResourceLocation location, List<GltfPrimitive> primitives,
              Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures, List<GltfNode> nodes,
              List<GltfScene> scenes, int defaultScene, List<GltfAnimation> animations,
              List<GltfSkin> skins, int[] nodeOrder, Matrix4f[] restTransforms,
              GltfMaterialLibrary materials) {
        this.materials = materials;
        this.location = location;
        this.primitives = List.copyOf(primitives);
        this.embeddedTextures = Map.copyOf(embeddedTextures);
        textureLocations = java.util.Set.copyOf(embeddedTextures.keySet());
        this.nodes = List.copyOf(nodes);
        this.nodeOrder = nodeOrder;
        if (restTransforms == null) {
            restTransforms = new Matrix4f[nodes.size()];
            for (int index : nodeOrder) {
                GltfNode node = nodes.get(index);
                Matrix4f local = node.localTransform(null, null);
                restTransforms[index] = node.parent() < 0 ? local : restTransforms[node.parent()].mul(local, local);
            }
        }
        this.restTransforms = restTransforms;
        for (GltfAnimation animation : animations) for (GltfAnimation.Channel channel : animation.channels()) {
            if (channel.path() != GltfAnimation.Path.WEIGHTS) movable.set(channel.node());
        }
        this.scenes = List.copyOf(scenes);
        this.sceneMembership = new BitSet[scenes.size()];
        this.defaultScene = defaultScene;
        this.animations = List.copyOf(animations);
        this.skins = List.copyOf(skins);
        this.animationNames = this.animations.stream().map(GltfAnimation::name).toList();
        for (GltfAnimation animation : animations) animationsByName.putIfAbsent(animation.name(), animation);
        poseLimit = Math.max(MIN_POSES, Math.min(MAX_POSES, MAX_POSE_NODES / Math.max(1, nodes.size())));
        this.sceneNames = this.scenes.stream().map(GltfScene::name).toList();
        this.nodeNames = this.nodes.stream().map(GltfNode::name).toList();
        for (int node = 0; node < nodes.size(); node++) nodesByName.putIfAbsent(nodeNames.get(node), node);
        this.hasBlendedPrimitives = primitives.stream()
                .anyMatch(primitive -> primitive.material().alphaMode() == GltfMaterial.AlphaMode.BLEND);
        this.hasTransmission = primitives.stream().anyMatch(primitive -> primitive.material().transmissive());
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

    List<GltfPrimitive> primitives(GltfRenderOptions options) {
        return options.appearance() == GltfAppearance.DEFAULT ? primitives
                : materials.select(this, primitives, options.appearance()).primitives();
    }

    private GltfAppearance untinted(GltfRenderOptions options) {
        return options.appearance() == GltfAppearance.DEFAULT ? GltfAppearance.DEFAULT : materials.separateTint(options.appearance()).untinted();
    }

    boolean hasBlendedPrimitives(GltfRenderOptions options) {
        var look = untinted(options);
        return look == GltfAppearance.DEFAULT ? hasBlendedPrimitives : materials.select(this, primitives, look).blended();
    }

    public List<String> materialNames() {
        return materials.names();
    }

    public List<String> variantNames() {
        return materials.variants();
    }

    public Optional<GltfMaterial> material(int index) {
        return materials.material(index);
    }

    public GltfModelStatistics statistics() {
        return statistics;
    }

    public boolean supportsIconCache(GltfRenderOptions options) {
        return !options.animated() && options.nodeRotationOffsets().isEmpty() && options.dissolve() == 0
                && !hasDeformation && !hasBlendedPrimitives(options) && !hasTransmission(options)
                && (options.appearance() == GltfAppearance.DEFAULT || !options.appearance().usesExternalTextures())
                && me.danialisntcool.gltfapi.api.client.GltfMaterialRenderers.find(location) == null;
    }

    public GltfBounds renderBounds(GltfRenderOptions options) {
        return bounds(renderState(options));
    }

    public List<String> animationNames() {
        return animationNames;
    }

    public Map<String, GltfAnimationClip> animationClips() {
        if (animationClips == null) {
            Map<String, GltfAnimationClip> clips = new HashMap<>();
            for (GltfAnimation animation : animations) {
                clips.computeIfAbsent(animation.name(), name -> animation.timing());
            }
            animationClips = Map.copyOf(clips);
        }
        return animationClips;
    }

    public List<String> sceneNames() {
        return sceneNames;
    }

    public String defaultSceneName() {
        return sceneNames.get(defaultScene);
    }

    public Optional<Matrix4f> nodeTransform(int node, GltfRenderOptions options) {
        if (node < 0 || node >= nodes.size()) return Optional.empty();
        GltfRenderState state = renderState(options);
        return state.visibleNodes().get(node) ? Optional.of(new Matrix4f(state.transforms()[node])) : Optional.empty();
    }

    public Optional<Matrix4f> nodeTransform(String name, GltfRenderOptions options) {
        Integer node = nodesByName.get(name);
        return node == null ? Optional.empty() : nodeTransform(node, options);
    }

    public List<String> nodeNames() {
        return nodeNames;
    }

    GltfRenderState renderState(GltfRenderOptions options) {
        boolean shared = !calledFromOutside();
        if (shared && editedFrame >= 0 && editedFrame != GltfFrame.index()
                && me.danialisntcool.gltfapi.client.GltfClientConfig.MERGE_PARTS.get()) joinAgain();
        long revision = options.nodeRotationOffsets().revision();
        if (shared && options == lastOptions && revision == lastRevision) {
            lastState.frame = GltfFrame.index();
            GltfRenderMetrics.poseHit();
            return lastState;
        }
        GltfRenderState state = renderState(options.animation(), options.animationTimeSeconds(), options.scene(),
                options.nodeRotationOffsets(), options.animationPose(), options.nodes());
        if (shared) {
            lastOptions = options;
            lastRevision = revision;
            lastState = state;
        }
        return state;
    }

    GltfRenderState renderState(String animationName, float animationTime, String sceneName,
                                GltfNodeRotationOffsets rotationOffsets) {
        return renderState(animationName, animationTime, sceneName, rotationOffsets, null, GltfNodeOverrides.NONE);
    }

    // Server logic in single-player may ask for bounds or sockets. Such calls must not touch the render caches.
    private boolean calledFromOutside() {
        return owner != null && owner != Thread.currentThread();
    }

    synchronized void missing(String kind, String name) {
        var names = missingNames.computeIfAbsent(kind, ignored -> new java.util.HashSet<>());
        if (names.size() < 128 && names.add(name))
            LOGGER.warn("Unknown glTF {} '{}' in {}, using the model default", kind, name, location);
    }

    private GltfRenderState renderState(String animationName, float animationTime, String sceneName,
                                        GltfNodeRotationOffsets rotationOffsets, GltfAnimationPose layers, GltfNodeOverrides edits) {
        if (sceneName != null && !sceneNames.contains(sceneName)) {
            missing("scene", sceneName);
            sceneName = null;
        }
        if (calledFromOutside()) {
            return calculateRenderState(animationName, animationTime, sceneName, rotationOffsets, layers, edits,
                    layers == null ? null : new GltfAnimationMixer(animations, nodes, nodeOrder, this), new GltfPoseWorkspace(nodes));
        }
        if (animationName == null && layers == null && edits.isEmpty() && rotationOffsets.isEmpty()) {
            GltfRenderState cached = staticRenderStates.get(sceneName);
            if (cached != null) {
                GltfRenderMetrics.poseHit();
                return cached;
            }
            GltfRenderState state = calculateRenderState(null, 0.0F, sceneName, rotationOffsets, null, GltfNodeOverrides.NONE, null, null);
            staticRenderStates.put(sceneName, state);
            return state;
        }
        PoseKey key = new PoseKey(animationName, animationName == null ? 0 : Float.floatToIntBits(animationTime),
                sceneName, rotationOffsets.isEmpty() ? null : rotationOffsets.snapshot(), layers, edits);
        GltfRenderState cached = recentRenderStates.get(key);
        long frame = GltfFrame.index();
        if (cached != null) {
            cached.frame = frame;
            GltfRenderMetrics.poseHit();
            return cached;
        }
        if (layers != null && mixer == null) mixer = new GltfAnimationMixer(animations, nodes, nodeOrder, this);
        if (workspace == null) workspace = new GltfPoseWorkspace(nodes);
        GltfRenderState state = calculateRenderState(animationName, animationTime, sceneName, rotationOffsets, layers, edits, mixer, workspace);
        state.frame = frame;
        recentRenderStates.put(key, state);
        var oldest = recentRenderStates.values().iterator();
        while (recentRenderStates.size() > Math.max(1, ModMetadata.POSE_CACHE_ENTRIES)
                && (oldest.next().frame < frame - 1 || recentRenderStates.size() > poseLimit)) oldest.remove();
        return state;
    }

    private record PoseKey(String animation, int time, String scene,
                           GltfNodeRotationOffsets rotations, GltfAnimationPose layers, GltfNodeOverrides edits) {
    }

    private GltfRenderState calculateRenderState(String animationName, float animationTime, String sceneName,
                                                 GltfNodeRotationOffsets rotationOffsets, GltfAnimationPose layers, GltfNodeOverrides edits,
                                                 GltfAnimationMixer mixer, GltfPoseWorkspace poses) {
        BitSet visible = sceneMembership(sceneName == null ? defaultScene : sceneNames.indexOf(sceneName));
        boolean customized = !edits.isEmpty();
        BitSet hiddenTrees = null;
        if (customized) visible = (BitSet) visible.clone();
        boolean moving = layers != null || animationName != null;
        if (moving) poses.begin();
        if (layers != null) {
            mixer.apply(layers, poses);
        } else if (animationName != null) {
            GltfAnimation animation = animationsByName.get(animationName);
            if (animation == null) missing("animation", animationName);
            else animation.apply(animationTime, poses);
        }
        Matrix4f[] transforms = restTransforms.clone();
        float[][] morphWeights = new float[nodes.size()][];
        Quaternionf rotationOffset = rotationOffsets.isEmpty() ? null : new Quaternionf();
        boolean loose = false;
        for (int index : nodeOrder) {
            GltfNode node = nodes.get(index);
            GltfNode.NodePose pose = moving ? poses.moved(index) : null;
            morphWeights[index] = pose == null ? node.weights() : pose.weights().length == 0 ? NO_WEIGHTS : pose.weights().clone();
            boolean hasOffset = rotationOffset != null && rotationOffsets.resolve(index, node.name(), rotationOffset);
            int parent = node.parent();
            GltfNodeOverrides.Edit edit = customized ? edits.resolve(index, node.name()) : null;
            if (hasOffset || edit != null) loose |= noticeEdit(index);
            if (customized) {
                boolean inherited = parent >= 0 && hiddenTrees != null && hiddenTrees.get(parent);
                if (inherited || edit != null && edit.visibility() == GltfNodeOverrides.Visibility.HIDDEN_TREE) {
                    if (hiddenTrees == null) hiddenTrees = new BitSet(nodes.size());
                    hiddenTrees.set(index);
                    visible.clear(index);
                } else if (edit != null && edit.visibility() == GltfNodeOverrides.Visibility.HIDDEN) {
                    visible.clear(index);
                }
            }
            boolean transform = edit != null && edit.transforms();
            if (pose == null && !hasOffset && !transform && (parent < 0 || transforms[parent] == restTransforms[parent])) continue;
            Matrix4f local = node.localTransform(pose, hasOffset ? rotationOffset : null);
            if (transform) {
                local.setTranslation(local.m30() + edit.x(), local.m31() + edit.y(), local.m32() + edit.z());
                local.scale(edit.sx(), edit.sy(), edit.sz());
            }
            transforms[index] = parent < 0 ? local : transforms[parent].mul(local, local);
        }
        GltfRenderState state = new GltfRenderState(transforms, visible, morphWeights);
        state.loose = loose;
        return state;
    }

    private boolean noticeEdit(int node) {
        if (parts == null || calledFromOutside()) return true;
        if (!edited.get(node)) {
            edited.set(node);
            movable.set(node);
            editedFrame = GltfFrame.index();
        }
        return editedFrame >= 0;
    }

    static Matrix4f place(GltfPrimitive primitive, GltfRenderState state) {
        return primitive.placeNode() >= 0 ? state.transforms()[primitive.placeNode()] : IDENTITY;
    }

    void joinParts() {
        var joined = GltfPartMerger.merge(primitives, nodes, restTransforms, scenes, movable, edited, materials, skins.size());
        parts = joined.parts();
        partJoints = joined.joints();
    }

    List<GltfPrimitive> parts(GltfRenderOptions options, GltfRenderState state) {
        return parts(options, state, options.appearance());
    }

    List<GltfPrimitive> untintedParts(GltfRenderOptions options, GltfRenderState state) {
        return parts(options, state, copyTint(options) == 0 ? options.appearance() : untinted(options));
    }

    // Zero when the copies of this look have no colour of their own. Sorted and refracting parts keep separate materials.
    int copyTint(GltfRenderOptions options) {
        if (options.appearance() == GltfAppearance.DEFAULT) return 0;
        int tint = materials.separateTint(options.appearance()).tint();
        return tint == 0 || hasBlendedPrimitives(options) || hasTransmission(options) ? 0 : tint;
    }

    private List<GltfPrimitive> primitives(GltfAppearance appearance) {
        return appearance == GltfAppearance.DEFAULT ? primitives : materials.select(this, primitives, appearance).primitives();
    }

    private List<GltfPrimitive> parts(GltfRenderOptions options, GltfRenderState state, GltfAppearance appearance) {
        if (parts == null || !me.danialisntcool.gltfapi.client.GltfClientConfig.MERGE_PARTS.get()) return primitives(appearance);
        if (state.joined == 0) state.joined = joins(state) ? JOINED : SEPARATE;
        if (state.joined == SEPARATE) return primitives(appearance);
        if (appearance == GltfAppearance.DEFAULT) return parts;
        var selected = materials.select(this, parts, appearance, true);
        return selected.seeThroughParts() ? primitives(appearance) : selected.primitives();
    }

    List<GltfPrimitive> joinedParts() {
        return parts;
    }

    private void joinAgain() {
        editedFrame = -1;
        var before = new java.util.HashSet<>(parts);
        primitives.forEach(before::remove);
        before.forEach(GltfPrimitive::close);
        materials.clear();
        staticRenderStates.clear();
        recentRenderStates.clear();
        lastOptions = null;
        lastState = null;
        joinParts();
        if (owner != null) uploadParts();
    }

    private void uploadParts() {
        var whole = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<GltfPrimitive, Boolean>());
        for (GltfPrimitive part : parts) whole.add(part.geometryOwner());
        for (GltfPrimitive primitive : primitives) if (!whole.contains(primitive.geometryOwner())) primitive.uploadLater();
        for (GltfPrimitive part : whole) if (!part.uploaded()) part.upload();
    }

    private boolean joins(GltfRenderState state) {
        if (state.loose) return false;
        for (var joints : partJoints) {
            for (int node : joints.nodes()) {
                if ((node >= 0 && state.transforms()[node].determinant3x3() < 0) != joints.mirrored()) return false;
            }
        }
        return true;
    }

    List<GltfPrimitive> boundedParts(GltfRenderState state) {
        if (parts == null || calledFromOutside()) return primitives;
        if (state.joined == 0) state.joined = joins(state) ? JOINED : SEPARATE;
        return state.joined == JOINED ? parts : primitives;
    }

    boolean visible(GltfPrimitive primitive, GltfRenderState state) {
        if (!primitive.singleJoint()) return state.visibleNodes().get(primitive.nodeIndex());
        for (int node : partJoints.get(primitive.skinIndex() - skins.size()).shown()) if (state.visibleNodes().get(node)) return true;
        return false;
    }

    private float[] partMatrices(GltfPartMerger.Joints joints, GltfRenderState state) {
        float[] result = new float[joints.nodes().length * 16];
        for (int slot = 0; slot < joints.nodes().length; slot++) {
            int node = joints.nodes()[slot];
            (!state.visibleNodes().get(joints.shown()[slot]) ? HIDDEN : node < 0 ? IDENTITY : state.transforms()[node]).get(result, slot * 16);
        }
        return result;
    }

    BitSet defaultSceneMembership() {
        return sceneMembership(defaultScene);
    }

    private synchronized BitSet sceneMembership(int sceneIndex) {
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
        int skinIndex = primitive.skinIndex();
        long nodeAndSkin = ((long) primitive.placeNode() << 32) | Integer.toUnsignedLong(skinIndex);
        float[] cached = state.cachedSkinMatrices(nodeAndSkin);
        if (cached != null) {
            return cached;
        }
        if (skinIndex >= skins.size()) {
            float[] placed = partMatrices(partJoints.get(skinIndex - skins.size()), state);
            state.cacheSkinMatrices(nodeAndSkin, placed);
            return placed;
        }
        GltfSkin skin = skins.get(skinIndex);
        Matrix4f inverseMeshTransform = primitive.placeNode() >= 0 ? new Matrix4f(place(primitive, state)).invert() : IDENTITY;
        float[] result = new float[skin.joints().length * 16];
        Matrix4f matrix = new Matrix4f();
        for (int jointIndex = 0; jointIndex < skin.joints().length; jointIndex++) {
            inverseMeshTransform.mul(state.transforms()[skin.joints()[jointIndex]], matrix)
                    .mul(skin.inverseBindMatrices().get(jointIndex));
            matrix.get(result, jointIndex * 16);
        }
        state.cacheSkinMatrices(nodeAndSkin, result);
        return result;
    }

    boolean hasBlendedPrimitives() {
        return hasBlendedPrimitives;
    }

    boolean hasDeformation() {
        return hasDeformation;
    }

    boolean glows(GltfRenderOptions options) {
        for (GltfPrimitive primitive : primitives(options)) {
            GltfMaterial material = primitive.material();
            if (material.unlit() || material.emissiveRed() > 0 || material.emissiveGreen() > 0 || material.emissiveBlue() > 0) return true;
        }
        return false;
    }

    boolean hasTransmission(GltfRenderOptions options) {
        var look = untinted(options);
        return look == GltfAppearance.DEFAULT ? hasTransmission : materials.select(this, primitives, look).transmissive();
    }

    boolean mirrored(GltfPrimitive primitive, GltfRenderState state, Matrix4f transform) {
        if (primitive.skinIndex() < 0) return transform.determinant3x3() < 0;
        if (primitive.singleJoint()) return partJoints.get(primitive.skinIndex() - skins.size()).mirrored();
        int root = skins.get(primitive.skinIndex()).root();
        return root >= 0 && state.transforms()[root].determinant3x3() < 0;
    }

    GltfBounds bounds(GltfRenderState state) {
        if (state.bounds == null) state.bounds = GltfPosedBounds.calculate(this, state);
        return state.bounds;
    }

    Map<ResourceLocation, GltfEmbeddedTexture> embeddedTextures() {
        return embeddedTextures;
    }

    List<String> lostImages() {
        return lostImages;
    }

    Integer neutralTexel(ResourceLocation id) {
        for (GltfMaterial material : materials.available()) {
            if (uses(material.baseColorTexture(), id)) return null;
            if (uses(material.normalTexture(), id)) return 0xffff8080;
            if (uses(material.emissiveTexture(), id)) return 0xff000000;
            for (int slot = 0; slot < GltfMaterialExtensions.TEXTURES; slot++) {
                if (!uses(material.extensions().texture(slot), id)) continue;
                return switch (slot) {
                    case GltfMaterialExtensions.CLEARCOAT_NORMAL -> 0xffff8080;
                    case GltfMaterialExtensions.CLEARCOAT, GltfMaterialExtensions.TRANSMISSION, GltfMaterialExtensions.THICKNESS,
                         GltfMaterialExtensions.SHEEN_COLOR -> 0xff000000;
                    default -> -1;
                };
            }
        }
        return -1;
    }

    private static boolean uses(GltfTextureInfo info, ResourceLocation id) {
        return info != null && info.texture().equals(id);
    }

    boolean usesTexture(ResourceLocation id) {
        return textureLocations.contains(id);
    }

    java.util.Set<ResourceLocation> textures() {
        return textureLocations;
    }

    int parent(int node) {
        return nodes.get(node).parent();
    }

    int[] children(int node) {
        return nodes.get(node).children();
    }

    boolean hasMesh(int node) {
        return nodes.get(node).mesh() >= 0;
    }

    BitSet jointNodes() {
        if (jointNodes == null) {
            jointNodes = new BitSet(nodes.size());
            for (GltfSkin skin : skins) for (int joint : skin.joints()) jointNodes.set(joint);
        }
        return jointNodes;
    }

    long uploadedBytes() {
        long bytes = 0;
        for (GltfPrimitive primitive : primitives) bytes += primitive.uploadedBytes();
        if (parts != null) for (GltfPrimitive part : parts) if (part.joined()) bytes += part.uploadedBytes();
        return bytes;
    }

    void discardEmbeddedTextureData() {
        embeddedTextures = Map.of();
    }

    boolean requiresCpuDeformation() {
        return requiresCpuDeformation;
    }

    void upload() {
        owner = Thread.currentThread();
        requiresCpuDeformation = false;
        if (parts == null) for (GltfPrimitive primitive : primitives) primitive.upload();
        else uploadParts();
        for (GltfPrimitive primitive : primitives) {
            if (primitive.morphTargetCount() > 0 && primitive.morphTexture() == 0) requiresCpuDeformation = true;
        }
    }

    @Override
    public void close() {
        for (GltfPrimitive primitive : primitives) {
            primitive.close();
        }
        if (parts != null) parts.forEach(GltfPrimitive::close);
        materials.clear();
        staticRenderStates.clear();
        recentRenderStates.clear();
        lastOptions = null;
        lastState = null;
    }

    private GltfModelStatistics calculateStatistics() {
        int vertices = 0;
        int triangles = 0;
        long gpuBytes = 0L;
        Vector3f minimum = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f maximum = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f transformed = new Vector3f();
        GltfRenderState rest = new GltfRenderState(restTransforms, defaultSceneMembership(),
                nodes.stream().map(GltfNode::weights).toArray(float[][]::new));
        boolean anything = primitives.stream().anyMatch(primitive -> rest.visibleNodes().get(primitive.nodeIndex()));
        for (GltfPrimitive primitive : primitives) {
            float[] positions = primitive.positions();
            Matrix4f transform = primitive.skinIndex() < 0 ? primitive.transform() : place(primitive, rest);
            vertices += positions.length / 3;
            triangles += primitive.indices().length / 3;
            long vertexSize = (primitive.skinIndex() >= 0 ? 68L : 36L)
                    + 12L * primitive.morphStride() * primitive.morphTargetCount()
                    + GltfPrimitive.surfaceStride(primitive.tangents() != null, primitive.additionalUvs().length);
            if (primitive.geometryOwner() == primitive) {
                gpuBytes += (long) (positions.length / 3) * vertexSize
                        + (long) primitive.indices().length * Integer.BYTES;
            }
            if (positions.length == 0 || anything && !rest.visibleNodes().get(primitive.nodeIndex())) continue;
            boolean deformed = primitive.deforms();
            if (deformed) positions = GltfRenderer.deformGeometry(primitive,
                    primitive.skinIndex() < 0 ? null : skinMatrices(primitive, rest), rest.morphWeights()[primitive.nodeIndex()]).positions();
            for (Matrix4f instance : primitive.instances()) {
                Matrix4f instanceTransform = new Matrix4f(transform).mul(instance);
                if (!deformed && primitive.includeAxisAlignedBounds(instanceTransform, minimum, maximum, transformed)) continue;
                for (int offset = 0; offset < positions.length; offset += 3) {
                    instanceTransform.transformPosition(
                            positions[offset], positions[offset + 1], positions[offset + 2], transformed);
                    minimum.min(transformed);
                    maximum.max(transformed);
                }
            }
        }
        if (!Float.isFinite(minimum.x)) {
            minimum.zero();
            maximum.zero();
        }
        return new GltfModelStatistics(primitives.size(), vertices, triangles, gpuBytes, minimum, maximum);
    }

}
