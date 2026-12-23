package me.danialisntcool.gltfapi.client.gltf;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.slf4j.Logger;

import java.util.BitSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

public final class GltfBakedGeometry {
    public interface Quads {
        void begin(Direction direction, Direction hiddenBehind);

        void vertex(float x, float y, float z, int red, int green, int blue, int alpha, float u, float v, float nx, float ny, float nz);

        void end();
    }

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ResourceLocation, GltfModel> LOADED = new ConcurrentHashMap<>();
    private static final Set<ResourceLocation> TILED = ConcurrentHashMap.newKeySet();

    private GltfBakedGeometry() {
    }

    public static void release() {
        LOADED.clear();
        TILED.clear();
    }

    public static void bake(ResourceLocation model, Matrix4f root, TextureAtlasSprite sprite, Quads output) {
        GltfModel loaded = LOADED.computeIfAbsent(model, id -> GltfLoader.loadGeometry(Minecraft.getInstance().getResourceManager(), id));
        BitSet visible = loaded.defaultSceneMembership();
        for (GltfPrimitive primitive : loaded.primitives()) {
            if (!visible.get(primitive.nodeIndex())) continue;
            if (primitive.skinIndex() >= 0 || primitive.morphTargetCount() > 0) {
                throw new IllegalArgumentException("Baked glTF models cannot contain skins or morph targets: " + model);
            }
            for (Matrix4f instance : primitive.instances()) {
                Matrix4f placed = new Matrix4f(root).mul(primitive.transform()).mul(instance);
                bake(model, primitive, placed, placed.determinant3x3() < 0, sprite, output);
            }
        }
    }

    static void bake(ResourceLocation model, GltfPrimitive primitive, Matrix4f transform, boolean mirrored,
                     TextureAtlasSprite sprite, Quads output) {
        side(model, primitive, transform, mirrored, 1, sprite, output);
        if (primitive.material().doubleSided()) side(model, primitive, transform, !mirrored, -1, sprite, output);
    }

    // Moves a triangle into the sprite. An atlas cannot repeat a texture, so tiled parts are cut at the edge.
    private static void intoSprite(ResourceLocation model, float[] uvs, int[] corners, int count, float[] result) {
        for (int axis = 0; axis < 2; axis++) {
            float low = Float.POSITIVE_INFINITY, high = Float.NEGATIVE_INFINITY;
            for (int corner = 0; corner < count; corner++) {
                low = Math.min(low, uvs[corners[corner] * 2 + axis]);
                high = Math.max(high, uvs[corners[corner] * 2 + axis]);
            }
            float shift = low >= -0.001F && high <= 1.001F ? 0 : (float) Math.floor(low + 0.001F);
            if (high - shift > 1.001F && TILED.add(model)) {
                LOGGER.warn("Baked glTF model {} repeats its texture, which the block atlas cannot do. Keep its UVs between 0 and 1", model);
            }
            for (int corner = 0; corner < count; corner++) {
                result[corner * 2 + axis] = Math.max(0, Math.min(1, uvs[corners[corner] * 2 + axis] - shift));
            }
        }
    }

    private static void side(ResourceLocation model, GltfPrimitive primitive, Matrix4f transform, boolean mirrored, float side,
                             TextureAtlasSprite sprite, Quads output) {
        int[] indices = primitive.windingIndices(primitive.indices(), mirrored);
        float[] positions = primitive.positions(), normals = primitive.normals(), colors = primitive.colors();
        GltfMaterial material = primitive.material();
        Matrix3f normalTransform = new Matrix3f(transform).invert().transpose().scale(side);
        int[] corners = new int[4];
        float[] uvs = new float[8];
        Vector3f[] placed = {new Vector3f(), new Vector3f(), new Vector3f(), new Vector3f()};
        Vector3f normal = new Vector3f();
        for (int triangle = 0; triangle < indices.length; triangle += 3) {
            System.arraycopy(indices, triangle, corners, 0, 3);
            int count = triangle + 3 < indices.length && completes(positions, normals, indices, triangle + 3, corners) ? 4 : 3;
            if (count == 4) triangle += 3;
            normal.zero();
            for (int corner = 0; corner < count; corner++) {
                int index = corners[corner] * 3;
                normal.add(normals[index], normals[index + 1], normals[index + 2]);
                transform.transformPosition(placed[corner].set(positions[index], positions[index + 1], positions[index + 2]));
            }
            normalTransform.transform(normal);
            Direction direction = Direction.getNearest(normal.x, normal.y, normal.z);
            output.begin(direction, onFace(placed, count, normal, direction) ? direction : null);
            intoSprite(model, primitive.compatibleUvs(), corners, count, uvs);
            for (int vertex = 0; vertex < 4; vertex++) {
                int corner = Math.min(vertex, count - 1), index = corners[corner], color = index * 4;
                normalTransform.transform(normal.set(normals[index * 3], normals[index * 3 + 1], normals[index * 3 + 2])).normalize();
                output.vertex(placed[corner].x, placed[corner].y, placed[corner].z,
                        Math.round(GltfMaterial.srgb(colors[color] * material.red()) * 255.0F),
                        Math.round(GltfMaterial.srgb(colors[color + 1] * material.green()) * 255.0F),
                        Math.round(GltfMaterial.srgb(colors[color + 2] * material.blue()) * 255.0F),
                        Math.round(colors[color + 3] * material.alpha() * 255.0F),
                        sprite.getU0() + (sprite.getU1() - sprite.getU0()) * uvs[corner * 2],
                        sprite.getV0() + (sprite.getV1() - sprite.getV0()) * uvs[corner * 2 + 1],
                        normal.x, normal.y, normal.z);
            }
            output.end();
        }
    }

    // Two flat triangles with a common edge are one quad, which Minecraft cuts along that edge again.
    private static boolean completes(float[] positions, float[] normals, int[] indices, int next, int[] corners) {
        for (int turn = 0; turn < 3; turn++) {
            int a = corners[turn], b = corners[(turn + 1) % 3], c = corners[(turn + 2) % 3];
            for (int side = 0; side < 3; side++) {
                if (indices[next + side] != a || indices[next + (side + 1) % 3] != c) continue;
                int d = indices[next + (side + 2) % 3];
                float height = 0, size = 0;
                for (int axis = 0; axis < 3; axis++) {
                    float normal = normals[a * 3 + axis], edge = positions[d * 3 + axis] - positions[a * 3 + axis];
                    if (Math.abs(normal - normals[b * 3 + axis]) + Math.abs(normal - normals[c * 3 + axis]) + Math.abs(normal - normals[d * 3 + axis]) > 1e-3F) return false;
                    height += normal * edge;
                    size += edge * edge;
                }
                if (height * height > 1e-8F * size) return false;
                corners[0] = a;
                corners[1] = b;
                corners[2] = c;
                corners[3] = d;
                return true;
            }
        }
        return false;
    }

    private static boolean onFace(Vector3f[] corners, int count, Vector3f normal, Direction direction) {
        int axis = direction.getAxis().ordinal();
        float side = direction.getAxisDirection() == Direction.AxisDirection.POSITIVE ? 1 : 0;
        if (Math.abs(normal.get(axis)) < 0.999F * normal.length()) return false;
        for (int corner = 0; corner < count; corner++) for (int other = 0; other < 3; other++) {
            float value = corners[corner].get(other);
            if (other == axis ? Math.abs(value - side) > 1e-4F : value < -1e-4F || value > 1.0001F) return false;
        }
        return true;
    }
}
