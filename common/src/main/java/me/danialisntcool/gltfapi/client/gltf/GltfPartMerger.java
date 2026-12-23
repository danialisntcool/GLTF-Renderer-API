package me.danialisntcool.gltfapi.client.gltf;

import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class GltfPartMerger {
    static final int MAX_JOINTS = 256;
    private static final int MAX_PART_VERTICES = 8192;
    private static final int MAX_MESH_VERTICES = 16384;
    private static final long MAX_MERGED_VERTICES = 1 << 20;
    private static final int NO_NODE = -1;

    record Joints(int[] nodes, int[] shown, boolean mirrored) {
    }

    record Result(List<GltfPrimitive> parts, List<Joints> joints) {
    }

    private record Joint(int node, boolean own, BitSet scenes) {
    }

    private record Same(GltfMaterial material) {
        @Override
        public boolean equals(Object other) {
            return other instanceof Same same && same.material == material;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(material);
        }
    }

    private record Kind(Same material, Map<Integer, Same> variants, int skin, Joint anchor, boolean mirrored, boolean tangents, int uvs) {
    }

    private record Part(GltfPrimitive primitive, Joint joint, Matrix4f local, Vector3f center) {
        int vertices() {
            return primitive.positions().length / 3;
        }
    }

    private final List<GltfPrimitive> primitives;
    private final List<GltfNode> nodes;
    private final Matrix4f[] rest;
    private final List<GltfScene> scenes;
    private final BitSet movable;
    private final BitSet edited;
    private final GltfMaterialLibrary materials;
    private final int firstSkin;
    private final Map<Integer, BitSet> sceneSets = new HashMap<>();
    private final List<GltfPrimitive> parts = new ArrayList<>();
    private final List<Joints> joints = new ArrayList<>();

    private GltfPartMerger(List<GltfPrimitive> primitives, List<GltfNode> nodes, Matrix4f[] rest, List<GltfScene> scenes,
                           BitSet movable, BitSet edited, GltfMaterialLibrary materials, int firstSkin) {
        this.primitives = primitives;
        this.nodes = nodes;
        this.rest = rest;
        this.scenes = scenes;
        this.movable = movable;
        this.edited = edited;
        this.materials = materials;
        this.firstSkin = firstSkin;
    }

    static Result merge(List<GltfPrimitive> primitives, List<GltfNode> nodes, Matrix4f[] rest, List<GltfScene> scenes,
                        BitSet movable, BitSet edited, GltfMaterialLibrary materials, int firstSkin) {
        return new GltfPartMerger(primitives, nodes, rest, scenes, movable, edited, materials, firstSkin).run();
    }

    private Result run() {
        var groups = new LinkedHashMap<Kind, List<Part>>();
        long vertices = 0;
        for (GltfPrimitive primitive : primitives) {
            int count = primitive.positions().length / 3;
            if (!mergeable(primitive) || count > MAX_PART_VERTICES || vertices + count > MAX_MERGED_VERTICES) {
                parts.add(primitive);
                continue;
            }
            vertices += count;
            Part part = part(primitive);
            boolean skinned = primitive.skinIndex() >= 0;
            groups.computeIfAbsent(new Kind(new Same(primitive.material()), variants(primitive), primitive.skinIndex(),
                    skinned ? part.joint : null, !skinned && mirrored(part.joint), primitive.tangents() != null,
                    primitive.additionalUvs().length), ignored -> new ArrayList<>()).add(part);
        }
        groups.forEach(this::split);
        return new Result(List.copyOf(parts), List.copyOf(joints));
    }

    private Map<Integer, Same> variants(GltfPrimitive primitive) {
        var result = new HashMap<Integer, Same>();
        var mapping = materials.variantsOf(primitive);
        if (mapping != null) mapping.forEach((variant, material) -> result.put(variant, new Same(material)));
        return result;
    }

    private boolean mergeable(GltfPrimitive primitive) {
        GltfMaterial material = primitive.material();
        return material.alphaMode() != GltfMaterial.AlphaMode.BLEND && !material.transmissive() && primitive.morphTargetCount() == 0
                && primitive.indices().length > 0 && primitive.instances().size() == 1
                && (primitive.instances().get(0).properties() & Matrix4f.PROPERTY_IDENTITY) != 0
                && (primitive.skinIndex() < 0 || !edited.get(primitive.nodeIndex()));
    }

    private void split(Kind kind, List<Part> group) {
        int vertices = 0;
        var used = new LinkedHashMap<Joint, Integer>();
        for (Part part : group) {
            vertices += part.vertices();
            used.putIfAbsent(part.joint, used.size());
        }
        if (group.size() == 1) {
            parts.add(group.get(0).primitive);
            return;
        }
        if (vertices <= MAX_MESH_VERTICES && used.size() <= MAX_JOINTS) {
            parts.add(kind.skin >= 0 ? skinned(group) : rigid(kind, group, used));
            return;
        }
        Vector3f low = new Vector3f(Float.POSITIVE_INFINITY), high = new Vector3f(Float.NEGATIVE_INFINITY);
        for (Part part : group) {
            low.min(part.center);
            high.max(part.center);
        }
        int axis = high.sub(low).maxComponent();
        var sorted = new ArrayList<>(group);
        sorted.sort(Comparator.comparingDouble(part -> part.center.get(axis)));
        int middle = 0;
        for (int passed = 0; middle < sorted.size() - 1 && (middle == 0 || passed + sorted.get(middle).vertices() <= vertices / 2); middle++) {
            passed += sorted.get(middle).vertices();
        }
        split(kind, sorted.subList(0, middle));
        split(kind, sorted.subList(middle, sorted.size()));
    }

    private Part part(GltfPrimitive primitive) {
        int node = primitive.nodeIndex(), joint = node;
        Matrix4f local = new Matrix4f();
        while (joint >= 0 && !movable.get(joint)) {
            nodes.get(joint).localTransform(null, null).mul(local, local);
            joint = nodes.get(joint).parent();
        }
        float[] box = primitive.restBounds();
        Vector3f center = rest[node].transformPosition(new Vector3f(box[0] + box[3], box[1] + box[4], box[2] + box[5]).mul(0.5F));
        return new Part(primitive, new Joint(joint, joint == node, joint >= 0 ? null : scenesOf(node)), local, center);
    }

    private BitSet scenesOf(int node) {
        while (nodes.get(node).parent() >= 0) node = nodes.get(node).parent();
        int root = node;
        return sceneSets.computeIfAbsent(root, ignored -> {
            BitSet result = new BitSet(scenes.size());
            for (int scene = 0; scene < scenes.size(); scene++) {
                for (int other : scenes.get(scene).roots()) if (other == root) result.set(scene);
            }
            return result;
        });
    }

    private boolean mirrored(Joint joint) {
        return joint.node >= 0 && rest[joint.node].determinant3x3() < 0;
    }

    private GltfPrimitive skinned(List<Part> group) {
        Mesh mesh = new Mesh(group);
        for (Part part : group) mesh.append(part.primitive, null, 0);
        return mesh.build(group.get(0).primitive.skinIndex(), NO_NODE);
    }

    private GltfPrimitive rigid(Kind kind, List<Part> group, Map<Joint, Integer> used) {
        Mesh mesh = new Mesh(group);
        if (used.size() == 1) {
            for (Part part : group) mesh.append(part.primitive, part.local, 0);
            return mesh.build(-1, group.get(0).joint.node);
        }
        mesh.joints = new float[mesh.positions.length / 3 * 4];
        mesh.weights = new float[mesh.joints.length];
        int[] moving = new int[used.size()], shown = new int[used.size()];
        for (Part part : group) {
            int slot = used.get(part.joint);
            moving[slot] = part.joint.node;
            shown[slot] = part.primitive.nodeIndex();
            mesh.append(part.primitive, part.local, slot);
        }
        joints.add(new Joints(moving, shown, kind.mirrored));
        return mesh.build(firstSkin + joints.size() - 1, NO_NODE);
    }

    private static final class Mesh {
        private final GltfPrimitive first;
        private final float[] positions, normals, uv0, uv1, tangents, colors;
        private final float[][] uvs;
        private final int[] indices;
        private float[] joints, weights;
        private int vertices, corners;

        Mesh(List<Part> group) {
            first = group.get(0).primitive;
            int count = 0, triangles = 0;
            boolean colored = false;
            for (Part part : group) {
                count += part.vertices();
                triangles += part.primitive.indices().length;
                colored |= part.primitive.hasColors();
            }
            positions = new float[count * 3];
            normals = new float[count * 3];
            uv0 = new float[count * 2];
            uv1 = new float[count * 2];
            uvs = new float[first.additionalUvs().length][count * 2];
            tangents = first.tangents() == null ? null : new float[count * 4];
            colors = colored ? new float[count * 4] : null;
            indices = new int[triangles];
            if (first.skinIndex() >= 0) {
                joints = new float[count * 4];
                weights = new float[count * 4];
            }
        }

        void append(GltfPrimitive part, Matrix4f local, int joint) {
            int count = part.positions().length / 3;
            copy(part.textureCoordinates(), uv0, 2);
            copy(part.secondaryTextureCoordinates(), uv1, 2);
            for (int set = 0; set < uvs.length; set++) copy(part.additionalUvs()[set], uvs[set], 2);
            if (colors != null) {
                if (part.hasColors()) copy(part.colors(), colors, 4);
                else Arrays.fill(colors, vertices * 4, (vertices + count) * 4, 1);
            }
            boolean flip = local != null && local.determinant3x3() < 0;
            if (local == null) {
                copy(part.positions(), positions, 3);
                copy(part.normals(), normals, 3);
                if (tangents != null) copy(part.tangents(), tangents, 4);
                copy(part.joints(), joints, 4);
                copy(part.weights(), weights, 4);
            } else {
                place(part, local, count, flip);
                if (joints != null) for (int vertex = vertices; vertex < vertices + count; vertex++) {
                    joints[vertex * 4] = joint;
                    weights[vertex * 4] = 1;
                }
            }
            for (int index : part.windingIndices(part.indices(), flip)) indices[corners++] = vertices + index;
            vertices += count;
        }

        private void place(GltfPrimitive part, Matrix4f local, int count, boolean flip) {
            Matrix3f linear = new Matrix3f(local), normalMatrix = GltfInstances.normal(local, new Matrix3f());
            Vector3f vector = new Vector3f();
            for (int vertex = 0; vertex < count; vertex++) {
                int from = vertex * 3, to = (vertices + vertex) * 3;
                local.transformPosition(vector.set(part.positions()[from], part.positions()[from + 1], part.positions()[from + 2]));
                write(vector, positions, to);
                normalMatrix.transform(vector.set(part.normals()[from], part.normals()[from + 1], part.normals()[from + 2]));
                if (vector.lengthSquared() > 0 && vector.isFinite()) vector.normalize(); else vector.zero();
                write(vector, normals, to);
                if (tangents == null) continue;
                int source = vertex * 4, target = (vertices + vertex) * 4;
                linear.transform(vector.set(part.tangents()[source], part.tangents()[source + 1], part.tangents()[source + 2]));
                if (vector.lengthSquared() > 0) vector.normalize();
                write(vector, tangents, target);
                tangents[target + 3] = flip ? -part.tangents()[source + 3] : part.tangents()[source + 3];
            }
        }

        private static void write(Vector3f value, float[] target, int offset) {
            target[offset] = value.x;
            target[offset + 1] = value.y;
            target[offset + 2] = value.z;
        }

        private void copy(float[] source, float[] target, int components) {
            System.arraycopy(source, 0, target, vertices * components, source.length);
        }

        GltfPrimitive build(int skin, int node) {
            return new GltfPrimitive(positions, normals, uv0, uv1, uvs, tangents, colors, joints, weights,
                    new float[0][], new float[0][], null, indices, first, skin, node);
        }
    }
}
