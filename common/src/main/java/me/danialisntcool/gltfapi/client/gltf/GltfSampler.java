package me.danialisntcool.gltfapi.client.gltf;

import org.lwjgl.opengl.GL11;

public record GltfSampler(int magFilter, int minFilter, int wrapS, int wrapT) {
    public static final GltfSampler DEFAULT = new GltfSampler(9729, 9987, 10497, 10497);

    public GltfSampler {
        if ((magFilter != GL11.GL_NEAREST && magFilter != GL11.GL_LINEAR)
                || (minFilter != GL11.GL_NEAREST && minFilter != GL11.GL_LINEAR
                && (minFilter < GL11.GL_NEAREST_MIPMAP_NEAREST || minFilter > GL11.GL_LINEAR_MIPMAP_LINEAR))
                || !validWrap(wrapS) || !validWrap(wrapT)) {
            throw new IllegalArgumentException("Invalid glTF sampler filter or wrapping mode");
        }
    }

    private static boolean validWrap(int mode) {
        return mode == GL11.GL_REPEAT || mode == org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE
                || mode == org.lwjgl.opengl.GL14.GL_MIRRORED_REPEAT;
    }

    boolean usesMipmaps() {
        return minFilter != GL11.GL_NEAREST && minFilter != GL11.GL_LINEAR;
    }

    void apply(boolean mipmaps) {
        int min = mipmaps ? minFilter : switch (minFilter) {
            case GL11.GL_NEAREST_MIPMAP_NEAREST, GL11.GL_NEAREST_MIPMAP_LINEAR -> GL11.GL_NEAREST;
            case GL11.GL_LINEAR_MIPMAP_NEAREST, GL11.GL_LINEAR_MIPMAP_LINEAR -> GL11.GL_LINEAR;
            default -> minFilter;
        };
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, min);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, magFilter);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_S, wrapS);
        GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_WRAP_T, wrapT);
    }
}
