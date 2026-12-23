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
    // Four vertices make a quad. The last corner of a triangle comes twice.
    public interface Quads {
        void begin(Direction direction);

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
                Matrix4f local = primitive.transform().mul(instance);
                bake(model, primitive, new Matrix4f(root).mul(local), local.determinant3x3() < 0, sprite, output);
            }
        }
    }

    static void bake(ResourceLocation model, GltfPrimitive primitive, Matrix4f transform, boolean mirrored,
                     TextureAtlasSprite sprite, Quads output) {
        side(model, primitive, transform, mirrored, 1, sprite, output);
        if (primitive.material().doubleSided()) side(model, primitive, transform, !mirrored, -1, sprite, output);
    }

    // Moves a triangle into the sprite. An atlas cannot repeat a texture, so tiled parts are cut at the edge.
    private static void intoSprite(ResourceLocation model, float[] uvs, int[] corners, float[] result) {
        for (int axis = 0; axis < 2; axis++) {
            float low = Float.POSITIVE_INFINITY, high = Float.NEGATIVE_INFINITY;
            for (int corner : corners) {
                low = Math.min(low, uvs[corner * 2 + axis]);
                high = Math.max(high, uvs[corner * 2 + axis]);
            }
            float shift = low >= -0.001F && high <= 1.001F ? 0 : (float) Math.floor(low + 0.001F);
            if (high - shift > 1.001F && TILED.add(model)) {
                LOGGER.warn("Baked glTF model {} repeats its texture, which the block atlas cannot do. Keep its UVs between 0 and 1", model);
            }
            for (int corner = 0; corner < 3; corner++) {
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
        int[] corners = new int[3];
        float[] uvs = new float[6];
        Vector3f position = new Vector3f(), normal = new Vector3f();
        for (int triangle = 0; triangle < indices.length; triangle += 3) {
            System.arraycopy(indices, triangle, corners, 0, 3);
            normal.zero();
            for (int corner : corners) normal.add(normals[corner * 3], normals[corner * 3 + 1], normals[corner * 3 + 2]);
            normalTransform.transform(normal);
            output.begin(Direction.getNearest(normal.x, normal.y, normal.z));
            intoSprite(model, primitive.compatibleUvs(), corners, uvs);
            for (int vertex = 0; vertex < 4; vertex++) {
                int corner = Math.min(vertex, 2), index = corners[corner], color = index * 4;
                transform.transformPosition(position.set(positions[index * 3], positions[index * 3 + 1], positions[index * 3 + 2]));
                normalTransform.transform(normal.set(normals[index * 3], normals[index * 3 + 1], normals[index * 3 + 2])).normalize();
                output.vertex(position.x, position.y, position.z,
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
}
