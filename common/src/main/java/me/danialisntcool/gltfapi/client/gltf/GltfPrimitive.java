package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.GltfRendererApi;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.VertexFormat;
import me.danialisntcool.gltfapi.client.render.GltfVertexFormats;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Arrays;
import java.util.BitSet;
import me.danialisntcool.gltfapi.api.client.GltfBounds;

public final class GltfPrimitive implements AutoCloseable {
    private final float[] positions;
    private final float[] normals;
    private final GltfDeformedGeometry baseGeometry;
    private final float[] textureCoordinates;
    private final float[] secondaryTextureCoordinates;
    private final float[][] additionalUvs;
    private final float[] tangents;
    private final float[][] morphTangents;
    private final boolean extended;
    private final boolean layered;
    private int[] mirroredIndices;
    private float[] restBounds;
    private float[] colors;
    private final float[] joints;
    private final float[] weights;
    private final float[][] morphPositions;
    private final float[][] morphNormals;
    private final int[] indices;
    private final GltfMaterial material;
    private final Matrix4f transform;
    private final int nodeIndex;
    private final int skinIndex;
    private final List<Matrix4f> instances;
    private final Vector3f minimum;
    private final Vector3f maximum;
    private final Vector3f[] morphMinimum;
    private final Vector3f[] morphMaximum;
    private final BitSet activeJoints;
    private final float[] jointBoxes;
    private final int placeNode;
    private net.minecraft.client.renderer.RenderType compatibleType;
    private long compatibleFrame = -1;
    private boolean compatibleShadow;
    private final boolean singleJoint;
    private final GltfPrimitive variantOwner;
    private final GltfPrimitive owner;
    private final GltfPrimitive materialOwner;
    private final GltfPrimitive shaderVertexOwner;
    private final GltfPrimitive poseSource;
    static final int MAX_MORPH_TARGETS = 128;
    private int morphTexture;
    private GltfGpuBuffer vertexBuffer;
    private int[] sortedIndices;
    private final float[] compatibleUvs;
    private GltfTriangleSorter triangleSorter;
    private boolean merged;

    public GltfPrimitive(float[] positions, float[] normals, float[] textureCoordinates,
                         float[] secondaryTextureCoordinates, float[] colors,
                         float[] joints, float[] weights, float[][] morphPositions, float[][] morphNormals,
                         int[] indices, GltfMaterial material,
                         Matrix4f transform, int nodeIndex, int skinIndex,
                         List<Matrix4f> instances) {
        this(positions, normals, textureCoordinates, secondaryTextureCoordinates, new float[0][], null, colors,
                joints, weights, morphPositions, morphNormals, null, indices, material, transform, nodeIndex,
                skinIndex, instances);
    }

    GltfPrimitive(float[] positions, float[] normals, float[] textureCoordinates,
                  float[] secondaryTextureCoordinates, float[][] additionalUvs, float[] tangents, float[] colors,
                  float[] joints, float[] weights, float[][] morphPositions, float[][] morphNormals,
                  float[][] morphTangents, int[] indices, GltfMaterial material,
                  Matrix4f transform, int nodeIndex, int skinIndex,
                  List<Matrix4f> instances) {
        this(positions, normals, textureCoordinates, secondaryTextureCoordinates, additionalUvs, tangents, colors, joints, weights,
                morphPositions, morphNormals, morphTangents, indices, material, transform, nodeIndex, skinIndex, instances,
                skinIndex < 0 || spreads(instances) ? nodeIndex : -1, null, false);
    }

    GltfPrimitive(float[] positions, float[] normals, float[] textureCoordinates,
                  float[] secondaryTextureCoordinates, float[][] additionalUvs, float[] tangents, float[] colors,
                  float[] joints, float[] weights, float[][] morphPositions, float[][] morphNormals,
                  float[][] morphTangents, int[] indices, GltfPrimitive first, int skinIndex, int placeNode) {
        this(positions, normals, textureCoordinates, secondaryTextureCoordinates, additionalUvs, tangents, colors, joints, weights,
                morphPositions, morphNormals, morphTangents, indices, first.material, first.transform, first.nodeIndex, skinIndex,
                List.of(new Matrix4f()), placeNode, first.variantOwner, first.skinIndex < 0 && skinIndex >= 0);
    }

    private GltfPrimitive(float[] positions, float[] normals, float[] textureCoordinates,
                          float[] secondaryTextureCoordinates, float[][] additionalUvs, float[] tangents, float[] colors,
                          float[] joints, float[] weights, float[][] morphPositions, float[][] morphNormals,
                          float[][] morphTangents, int[] indices, GltfMaterial material,
                          Matrix4f transform, int nodeIndex, int skinIndex,
                          List<Matrix4f> instances, int placeNode, GltfPrimitive variantOwner, boolean singleJoint) {
        this.placeNode = placeNode;
        this.singleJoint = singleJoint;
        this.variantOwner = variantOwner == null ? this : variantOwner;
        this.additionalUvs = additionalUvs;
        this.tangents = tangents;
        this.morphTangents = morphTangents;
        this.layered = material.layered();
        this.extended = needsExtendedShader(material, tangents);
        owner = this;
        materialOwner = this;
        shaderVertexOwner = this;
        poseSource = this;
        activeJoints = new BitSet();
        this.positions = positions;
        this.normals = normals;
        this.baseGeometry = new GltfDeformedGeometry(positions, normals, tangents);
        this.textureCoordinates = textureCoordinates;
        this.secondaryTextureCoordinates = secondaryTextureCoordinates;
        this.colors = colors;
        this.joints = joints;
        this.weights = weights;
        this.morphPositions = morphPositions;
        this.morphNormals = morphNormals;
        this.indices = indices;
        this.material = material;
        this.transform = new Matrix4f(transform);
        this.nodeIndex = nodeIndex;
        this.skinIndex = skinIndex;
        this.instances = instances.stream().map(Matrix4f::new).toList();
        Vector3f minimum = new Vector3f(Float.POSITIVE_INFINITY);
        Vector3f maximum = new Vector3f(Float.NEGATIVE_INFINITY);
        Vector3f vertex = new Vector3f();
        for (int offset = 0; offset < positions.length; offset += 3) {
            vertex.set(positions[offset], positions[offset + 1], positions[offset + 2]);
            minimum.min(vertex);
            maximum.max(vertex);
        }
        if (positions.length == 0) {
            minimum.zero();
            maximum.zero();
        }
        this.minimum = new Vector3f(minimum);
        this.maximum = new Vector3f(maximum);
        morphMinimum = new Vector3f[morphPositions.length];
        morphMaximum = new Vector3f[morphPositions.length];
        for (int target = 0; target < morphPositions.length; target++) {
            boolean complete = positions.length != 0 && morphPositions[target].length == positions.length;
            Vector3f min = new Vector3f(complete ? Float.POSITIVE_INFINITY : 0);
            Vector3f max = new Vector3f(complete ? Float.NEGATIVE_INFINITY : 0);
            for (int offset = 0; offset < morphPositions[target].length; offset += 3) {
                vertex.set(morphPositions[target][offset], morphPositions[target][offset + 1], morphPositions[target][offset + 2]);
                min.min(vertex);
                max.max(vertex);
            }
            morphMinimum[target] = min;
            morphMaximum[target] = max;
        }
        for (int influence = 0; weights != null && influence < weights.length; influence++) {
            if (weights[influence] > 0) activeJoints.set((int) joints[influence]);
        }
        jointBoxes = weights == null ? null : jointBoxes(positions, joints, weights, activeJoints.length());
        GltfTextureInfo texture = material.baseColorTexture();
        this.compatibleUvs = texture == null ? textureCoordinates
                : texture.transformedCoordinates(uvs(texture.textureCoordinate()));
    }

    // A skinned vertex always lies between the points its joints would move it to, so one box per joint is enough.
    private static float[] jointBoxes(float[] positions, float[] joints, float[] weights, int count) {
        float[] boxes = new float[count * 6];
        for (int joint = 0; joint < count; joint++) {
            Arrays.fill(boxes, joint * 6, joint * 6 + 3, Float.POSITIVE_INFINITY);
            Arrays.fill(boxes, joint * 6 + 3, joint * 6 + 6, Float.NEGATIVE_INFINITY);
        }
        for (int influence = 0; influence < weights.length; influence++) {
            if (!(weights[influence] > 0)) continue;
            int box = (int) joints[influence] * 6, vertex = influence / 4 * 3;
            for (int axis = 0; axis < 3; axis++) {
                boxes[box + axis] = Math.min(boxes[box + axis], positions[vertex + axis]);
                boxes[box + 3 + axis] = Math.max(boxes[box + 3 + axis], positions[vertex + axis]);
            }
        }
        return boxes;
    }

    private static boolean needsExtendedShader(GltfMaterial material, float[] tangents) {
        return material.layered() || tangents != null && material.normalMapped() || material.usesAdditionalUvs();
    }

    private GltfPrimitive(GltfPrimitive source, Matrix4f transform, int node, int skin, List<Matrix4f> instances,
                          GltfMaterial selected, GltfPrimitive sharedMaterial, GltfPrimitive original) {
        owner = source.owner;
        materialOwner = sharedMaterial == null ? this : sharedMaterial;
        poseSource = original == null ? this : original;
        this.transform = new Matrix4f(transform);
        nodeIndex = node;
        skinIndex = skin;
        this.instances = instances;
        placeNode = node == source.nodeIndex ? source.placeNode : skin < 0 || spreads(instances) ? node : -1;
        singleJoint = owner.singleJoint;
        variantOwner = owner.variantOwner;
        positions = owner.positions;
        normals = owner.normals;
        baseGeometry = owner.baseGeometry;
        textureCoordinates = owner.textureCoordinates;
        secondaryTextureCoordinates = owner.secondaryTextureCoordinates;
        additionalUvs = owner.additionalUvs;
        tangents = owner.tangents;
        morphTangents = owner.morphTangents;
        layered = selected.layered();
        extended = needsExtendedShader(selected, tangents);
        GltfTextureInfo texture = selected.baseColorTexture();
        if (sharedMaterial != null) compatibleUvs = sharedMaterial.compatibleUvs;
        else if (texture == null) compatibleUvs = textureCoordinates;
        else if (texture.sameMapping(owner.material.baseColorTexture())) compatibleUvs = owner.compatibleUvs;
        else compatibleUvs = texture.transformedCoordinates(uvs(texture.textureCoordinate()));
        joints = owner.joints;
        weights = owner.weights;
        morphPositions = owner.morphPositions;
        morphNormals = owner.morphNormals;
        indices = owner.indices;
        material = selected;
        shaderVertexOwner = sharedMaterial != null ? sharedMaterial.shaderVertexOwner
                : sameShaderVertices(owner) ? owner : this;
        minimum = owner.minimum;
        maximum = owner.maximum;
        morphMinimum = owner.morphMinimum;
        morphMaximum = owner.morphMaximum;
        activeJoints = owner.activeJoints;
        jointBoxes = owner.jointBoxes;
    }

    GltfPrimitive forNode(Matrix4f transform, int node, int skin, List<Matrix4f> instances) {
        return new GltfPrimitive(this, transform, node, skin, instances, material, materialOwner, null);
    }

    GltfPrimitive withMaterial(GltfMaterial selected, GltfPrimitive sharedMaterial) {
        return new GltfPrimitive(this, transform, nodeIndex, skinIndex, instances, selected, sharedMaterial, poseSource);
    }

    GltfPrimitive shaderVertexOwner() {
        return shaderVertexOwner;
    }

    private boolean sameShaderVertices(GltfPrimitive other) {
        var m = other.material;
        boolean white = m.compatibleRed() == 1 && m.compatibleGreen() == 1 && m.compatibleBlue() == 1;
        return compatibleUvs == other.compatibleUvs && material.unlit() == m.unlit() && (white || material.glows() == m.glows())
                && java.util.Objects.equals(material.normalTexture(), m.normalTexture())
                && java.util.Objects.equals(material.baseColorTexture(), m.baseColorTexture())
                && material.compatibleRed() == m.compatibleRed() && material.compatibleGreen() == m.compatibleGreen()
                && material.compatibleBlue() == m.compatibleBlue() && material.compatibleAlpha() == m.compatibleAlpha();
    }

    GltfPrimitive materialOwner() {
        return materialOwner;
    }

    // Looking the material up hashes all of its values, so every copy in a frame shares one lookup.
    net.minecraft.client.renderer.RenderType compatibleType(boolean shadowPass) {
        if (materialOwner != this) return materialOwner.compatibleType(shadowPass);
        if (compatibleFrame != GltfFrame.index() || compatibleShadow != shadowPass) {
            compatibleType = GltfRenderer.compatibleRenderType(material, shadowPass);
            compatibleFrame = GltfFrame.index();
            compatibleShadow = shadowPass;
        }
        return compatibleType;
    }

    GltfPrimitive poseSource() {
        return poseSource;
    }

    GltfPrimitive geometryOwner() {
        return owner;
    }

    public float[] positions() {
        return positions;
    }

    public float[] normals() {
        return normals;
    }

    GltfDeformedGeometry baseGeometry() {
        return baseGeometry;
    }

    public float[] textureCoordinates() {
        return textureCoordinates;
    }

    public float[] colors() {
        if (owner != this) return owner.colors();
        if (colors == null) {
            colors = new float[positions.length / 3 * 4];
            Arrays.fill(colors, 1);
        }
        return colors;
    }

    boolean hasColors() {
        return owner.colors != null;
    }

    public float[] secondaryTextureCoordinates() {
        return secondaryTextureCoordinates;
    }

    float[] uvs(int set) {
        if (set == 1) return secondaryTextureCoordinates;
        return set > 1 && set - 2 < additionalUvs.length ? additionalUvs[set - 2] : textureCoordinates;
    }

    float[][] additionalUvs() {
        return additionalUvs;
    }

    float[] tangents() {
        return tangents;
    }

    float[][] morphTangents() {
        return morphTangents;
    }

    boolean extended() {
        return extended;
    }

    boolean layered() {
        return layered;
    }

    int morphStride() {
        return morphTangents == null ? 2 : 3;
    }

    int[] windingIndices(int[] ordered, boolean mirrored) {
        if (!mirrored) return ordered;
        if (ordered != indices) return reversed(ordered);
        if (owner.mirroredIndices == null) owner.mirroredIndices = reversed(indices);
        return owner.mirroredIndices;
    }

    private static int[] reversed(int[] source) {
        int[] result = source.clone();
        for (int index = 0; index + 2 < result.length; index += 3) {
            int swap = result[index + 1];
            result[index + 1] = result[index + 2];
            result[index + 2] = swap;
        }
        return result;
    }

    float[] compatibleUvs() {
        return compatibleUvs;
    }

    int[] sortedIndices(Matrix4f pose, float[] deformedPositions) {
        if (poseSource != this) return poseSource.sortedIndices(pose, deformedPositions);
        if (triangleSorter == null) {
            triangleSorter = new GltfTriangleSorter(indices);
        }
        return triangleSorter.sort(pose, deformedPositions);
    }

    int[] sortedTriangles() {
        return poseSource.triangleSorter == null ? null : poseSource.triangleSorter.order();
    }

    public int[] indices() {
        return indices;
    }

    public GltfMaterial material() {
        return material;
    }

    public Matrix4f transform() {
        return new Matrix4f(transform);
    }

    int nodeIndex() {
        return nodeIndex;
    }

    int skinIndex() {
        return skinIndex;
    }

    private static boolean spreads(List<Matrix4f> instances) {
        for (Matrix4f instance : instances) if ((instance.properties() & Matrix4f.PROPERTY_IDENTITY) == 0) return true;
        return false;
    }

    int placeNode() {
        return placeNode;
    }

    boolean singleJoint() {
        return singleJoint;
    }

    boolean joined() {
        return variantOwner != owner;
    }

    GltfPrimitive variantOwner() {
        return variantOwner;
    }

    int skinMode() {
        return skinIndex < 0 ? 0 : singleJoint ? 2 : 1;
    }

    int morphTargetCount() {
        return morphPositions.length;
    }

    float[] joints() {
        return joints;
    }

    float[] weights() {
        return weights;
    }

    float[][] morphPositions() {
        return morphPositions;
    }

    float[][] morphNormals() {
        return morphNormals;
    }

    boolean includeAxisAlignedBounds(Matrix4f matrix, Vector3f min, Vector3f max, Vector3f scratch) {
        if (matrix.m01() != 0 || matrix.m02() != 0 || matrix.m10() != 0 || matrix.m12() != 0
                || matrix.m20() != 0 || matrix.m21() != 0) return false;
        matrix.transformPosition(minimum, scratch);
        min.min(scratch);
        max.max(scratch);
        matrix.transformPosition(maximum, scratch);
        min.min(scratch);
        max.max(scratch);
        return true;
    }

    GltfBounds morphedBounds(float[] weights) {
        Vector3f min = new Vector3f(minimum);
        Vector3f max = new Vector3f(maximum);
        for (int target = 0; target < Math.min(weights.length, morphMinimum.length); target++) {
            float weight = weights[target];
            min.fma(weight, weight >= 0 ? morphMinimum[target] : morphMaximum[target]);
            max.fma(weight, weight >= 0 ? morphMaximum[target] : morphMinimum[target]);
        }
        return new GltfBounds(min, max);
    }

    BitSet activeJoints() {
        return activeJoints;
    }

    void morphOffsets(float[] weights, Vector3f low, Vector3f high) {
        low.zero();
        high.zero();
        for (int target = 0; target < Math.min(weights.length, morphMinimum.length); target++) {
            float weight = weights[target];
            low.fma(weight, weight >= 0 ? morphMinimum[target] : morphMaximum[target]);
            high.fma(weight, weight >= 0 ? morphMaximum[target] : morphMinimum[target]);
        }
    }

    void jointBox(int joint, Vector3f low, Vector3f high) {
        int offset = joint * 6;
        low.set(jointBoxes[offset], jointBoxes[offset + 1], jointBoxes[offset + 2]);
        high.set(jointBoxes[offset + 3], jointBoxes[offset + 4], jointBoxes[offset + 5]);
    }

    float[] restBounds() {
        if (owner.restBounds == null) {
            owner.restBounds = new float[]{minimum.x, minimum.y, minimum.z, maximum.x, maximum.y, maximum.z};
        }
        return owner.restBounds;
    }

    List<Matrix4f> instances() {
        return instances;
    }

    void uploadLater() {
        owner.merged = true;
    }

    boolean uploaded() {
        return vertexBuffer != null;
    }

    void upload() {
        if (owner != this) return;
        merged = false;
        RenderSystem.assertOnRenderThreadOrInit();
        close();
        vertexBuffer = buildVertexBuffer(indices);
        if (morphPositions.length > 0) morphTexture = GltfMorphTexture.upload(this);
    }

    private GltfGpuBuffer buildVertexBuffer(int[] orderedIndices) {
        VertexFormat format = skinMode() == 1 ? GltfVertexFormats.SKINNED_MODEL : GltfVertexFormats.MODEL;
        int vertexCount = positions.length / 3;
        long bytes = (long) vertexCount * format.getVertexSize();
        if (bytes > Integer.MAX_VALUE) throw new GltfLoadException("Vertex buffer exceeds the upload limit");
        ByteBuffer data = MemoryUtil.memAlloc((int) bytes);
        GltfGpuBuffer buffer;
        try {
            for (int i = 0; i < vertexCount; i++) {
                int xyz = i * 3, uv = i * 2, rgba = i * 4;
                data.putFloat(positions[xyz]).putFloat(positions[xyz + 1]).putFloat(positions[xyz + 2]);
                data.putFloat(textureCoordinates[uv]).putFloat(textureCoordinates[uv + 1]);
                data.putFloat(secondaryTextureCoordinates[uv]).putFloat(secondaryTextureCoordinates[uv + 1]);
                if (colors == null) data.putInt(-1);
                else for (int channel = 0; channel < 4; channel++) data.put((byte) Math.round(net.minecraft.util.Mth.clamp(colors[rgba + channel], 0, 1) * 255));
                for (int axis = 0; axis < 3; axis++) data.put((byte) Math.round(net.minecraft.util.Mth.clamp(normals[xyz + axis], -1, 1) * 127));
                data.put(singleJoint ? (byte) joints[rgba] : 0);
                if (skinMode() == 1) {
                    for (int j = 0; j < 4; j++) data.putFloat(joints[rgba + j]);
                    for (int j = 0; j < 4; j++) data.putFloat(weights[rgba + j]);
                }
            }
            buffer = new GltfGpuBuffer(format, data.flip(), orderedIndices);
            if (singleJoint) buffer.attachJoints();
        } finally {
            MemoryUtil.memFree(data);
        }
        if (tangents != null || additionalUvs.length > 0) uploadSurface(buffer, vertexCount);
        return buffer;
    }

    static int surfaceStride(boolean tangents, int additionalUvs) {
        return (tangents ? 8 : 0) + additionalUvs * 8;
    }

    private void uploadSurface(GltfGpuBuffer buffer, int vertexCount) {
        long bytes = (long) vertexCount * surfaceStride(tangents != null, additionalUvs.length);
        if (bytes > Integer.MAX_VALUE) throw new GltfLoadException("Vertex surface data exceeds the upload limit");
        ByteBuffer data = MemoryUtil.memAlloc((int) bytes);
        try {
            for (int vertex = 0; vertex < vertexCount; vertex++) {
                if (tangents != null) {
                    for (int axis = 0; axis < 4; axis++) data.putShort(snorm16(tangents[vertex * 4 + axis]));
                }
                for (float[] uv : additionalUvs) data.putFloat(uv[vertex * 2]).putFloat(uv[vertex * 2 + 1]);
            }
            buffer.attachSurface(data.flip(), tangents != null, additionalUvs.length);
        } catch (RuntimeException | LinkageError failure) {
            buffer.close();
            throw failure;
        } finally {
            MemoryUtil.memFree(data);
        }
    }

    static short snorm16(float value) {
        return (short) Math.round(Math.max(-1.0F, Math.min(1.0F, value)) * 32767.0F);
    }

    int morphTexture() {
        return owner.morphTexture;
    }

    boolean deforms() {
        return skinIndex >= 0 || morphPositions.length > 0;
    }

    long uploadedBytes() {
        return vertexBuffer == null ? 0 : vertexBuffer.storageBytes()
                + (morphTexture == 0 ? 0 : 4L * positions.length * morphTargetCount() * morphStride());
    }

    GltfGpuBuffer vertexBuffer() {
        if (owner != this) return owner.vertexBuffer();
        if (vertexBuffer == null && merged) vertexBuffer = buildVertexBuffer(indices);
        if (vertexBuffer == null || vertexBuffer.isInvalid()) {
            throw new IllegalStateException("glTF primitive has not been uploaded to the GPU | Support: "
                    + GltfRendererApi.SUPPORT_URL);
        }
        // A transparent variant may have sorted this shared index buffer on the previous draw.
        if (sortedIndices != null) {
            vertexBuffer.updateIndices(indices);
            sortedIndices = null;
        }
        return vertexBuffer;
    }

    GltfGpuBuffer sortedVertexBuffer(int[] orderedIndices) {
        if (owner != this) return owner.sortedVertexBuffer(orderedIndices);
        if (vertexBuffer == null) vertexBuffer();
        if (!Arrays.equals(sortedIndices, orderedIndices)) {
            vertexBuffer.updateIndices(orderedIndices);
            if (sortedIndices == null || sortedIndices.length != orderedIndices.length) {
                sortedIndices = new int[orderedIndices.length];
            }
            System.arraycopy(orderedIndices, 0, sortedIndices, 0, orderedIndices.length);
        }
        return vertexBuffer;
    }

    @Override
    public void close() {
        if (morphTexture != 0) {
            com.mojang.blaze3d.platform.GlStateManager._deleteTexture(morphTexture);
            morphTexture = 0;
        }
        if (vertexBuffer != null) {
            vertexBuffer.close();
            vertexBuffer = null;
        }
        merged = false;
        sortedIndices = null;
        mirroredIndices = null;
        triangleSorter = null;
    }
}
