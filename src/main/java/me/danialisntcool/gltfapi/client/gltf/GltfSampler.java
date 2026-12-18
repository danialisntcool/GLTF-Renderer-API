package me.danialisntcool.gltfapi.client.gltf;

import org.lwjgl.opengl.GL11;

public record GltfSampler(int magFilter, int minFilter, int wrapS, int wrapT) {
    public static final GltfSampler DEFAULT = new GltfSampler(9729, 9987, 10497, 10497);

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
