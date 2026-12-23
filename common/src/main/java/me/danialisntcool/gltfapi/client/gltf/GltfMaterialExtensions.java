package me.danialisntcool.gltfapi.client.gltf;

import java.util.Objects;

public record GltfMaterialExtensions(Clearcoat clearcoat, Transmission transmission, Volume volume, float ior,
                                     Sheen sheen, Specular specular, float emissiveStrength) {
    public static final float DEFAULT_IOR = 1.5F;
    static final int TEXTURES = 9;
    static final int CLEARCOAT = 0, CLEARCOAT_ROUGHNESS = 1, CLEARCOAT_NORMAL = 2, TRANSMISSION = 3, THICKNESS = 4,
            SHEEN_COLOR = 5, SHEEN_ROUGHNESS = 6, SPECULAR = 7, SPECULAR_COLOR = 8;

    public record Clearcoat(float factor, GltfTextureInfo texture, float roughness, GltfTextureInfo roughnessTexture,
                            GltfTextureInfo normalTexture, float normalScale) {
        public static final Clearcoat NONE = new Clearcoat(0, 0);

        public Clearcoat {
            unit(factor, "clearcoat");
            unit(roughness, "clearcoat roughness");
            finite(normalScale, "clearcoat normal scale");
        }

        public Clearcoat(float factor, float roughness) {
            this(factor, null, roughness, null, null, 1);
        }
    }

    public record Transmission(float factor, GltfTextureInfo texture) {
        public static final Transmission NONE = new Transmission(0);

        public Transmission {
            unit(factor, "transmission");
        }

        public Transmission(float factor) {
            this(factor, null);
        }
    }

    // Thickness is in mesh units. Attenuation distance is in blocks and may be infinite.
    public record Volume(float thickness, GltfTextureInfo thicknessTexture, float attenuationDistance,
                         float attenuationRed, float attenuationGreen, float attenuationBlue) {
        public static final Volume NONE = new Volume(0, Float.POSITIVE_INFINITY, 1, 1, 1);

        public Volume {
            nonNegative(thickness, "thickness");
            if (!(attenuationDistance > 0)) throw new IllegalArgumentException("Expected a positive attenuation distance");
            unit(attenuationRed, "attenuation color");
            unit(attenuationGreen, "attenuation color");
            unit(attenuationBlue, "attenuation color");
        }

        public Volume(float thickness, float attenuationDistance, float red, float green, float blue) {
            this(thickness, null, attenuationDistance, red, green, blue);
        }

        static float absorption(float color, float distance) {
            return Float.isInfinite(distance) ? 0 : (float) (-Math.log(Math.max(color, 1e-4F)) / distance);
        }
    }

    public record Sheen(float red, float green, float blue, GltfTextureInfo colorTexture,
                        float roughness, GltfTextureInfo roughnessTexture) {
        public static final Sheen NONE = new Sheen(0, 0, 0, 0);

        public Sheen {
            unit(red, "sheen color");
            unit(green, "sheen color");
            unit(blue, "sheen color");
            unit(roughness, "sheen roughness");
        }

        public Sheen(float red, float green, float blue, float roughness) {
            this(red, green, blue, null, roughness, null);
        }

        boolean active() {
            return red > 0 || green > 0 || blue > 0;
        }
    }

    public record Specular(float factor, GltfTextureInfo texture, float red, float green, float blue,
                           GltfTextureInfo colorTexture) {
        public static final Specular DEFAULT = new Specular(1, 1, 1, 1);

        public Specular {
            unit(factor, "specular");
            nonNegative(red, "specular color");
            nonNegative(green, "specular color");
            nonNegative(blue, "specular color");
        }

        public Specular(float factor, float red, float green, float blue) {
            this(factor, null, red, green, blue, null);
        }
    }

    public static final GltfMaterialExtensions NONE = new GltfMaterialExtensions(Clearcoat.NONE, Transmission.NONE,
            Volume.NONE, DEFAULT_IOR, Sheen.NONE, Specular.DEFAULT, 1);

    public GltfMaterialExtensions {
        Objects.requireNonNull(clearcoat);
        Objects.requireNonNull(transmission);
        Objects.requireNonNull(volume);
        Objects.requireNonNull(sheen);
        Objects.requireNonNull(specular);
        if (ior != 0 && !(ior >= 1 && ior < Float.POSITIVE_INFINITY)) {
            throw new IllegalArgumentException("Expected an index of refraction of 0 or at least 1");
        }
        nonNegative(emissiveStrength, "emissive strength");
    }

    public GltfMaterialExtensions withClearcoat(Clearcoat value) {
        return new GltfMaterialExtensions(value, transmission, volume, ior, sheen, specular, emissiveStrength);
    }

    public GltfMaterialExtensions withTransmission(Transmission value) {
        return new GltfMaterialExtensions(clearcoat, value, volume, ior, sheen, specular, emissiveStrength);
    }

    public GltfMaterialExtensions withVolume(Volume value) {
        return new GltfMaterialExtensions(clearcoat, transmission, value, ior, sheen, specular, emissiveStrength);
    }

    public GltfMaterialExtensions withIor(float value) {
        return new GltfMaterialExtensions(clearcoat, transmission, volume, value, sheen, specular, emissiveStrength);
    }

    public GltfMaterialExtensions withSheen(Sheen value) {
        return new GltfMaterialExtensions(clearcoat, transmission, volume, ior, value, specular, emissiveStrength);
    }

    public GltfMaterialExtensions withSpecular(Specular value) {
        return new GltfMaterialExtensions(clearcoat, transmission, volume, ior, sheen, value, emissiveStrength);
    }

    public GltfMaterialExtensions withEmissiveStrength(float value) {
        return new GltfMaterialExtensions(clearcoat, transmission, volume, ior, sheen, specular, value);
    }

    // An index of zero means total reflection.
    public float dielectricReflectance() {
        float ratio = (ior - 1) / (ior + 1);
        return ratio * ratio;
    }

    boolean layered() {
        return clearcoat.factor > 0 || transmission.factor > 0 || sheen.active() || ior != DEFAULT_IOR
                || !specular.equals(Specular.DEFAULT);
    }

    GltfTextureInfo texture(int slot) {
        return switch (slot) {
            case CLEARCOAT -> clearcoat.factor > 0 ? clearcoat.texture : null;
            case CLEARCOAT_ROUGHNESS -> clearcoat.factor > 0 ? clearcoat.roughnessTexture : null;
            case CLEARCOAT_NORMAL -> clearcoat.factor > 0 ? clearcoat.normalTexture : null;
            case TRANSMISSION -> transmission.factor > 0 ? transmission.texture : null;
            case THICKNESS -> transmission.factor > 0 && volume.thickness > 0 ? volume.thicknessTexture : null;
            case SHEEN_COLOR -> sheen.active() ? sheen.colorTexture : null;
            case SHEEN_ROUGHNESS -> sheen.active() ? sheen.roughnessTexture : null;
            case SPECULAR -> specular.factor > 0 ? specular.texture : null;
            case SPECULAR_COLOR -> specular.factor > 0 ? specular.colorTexture : null;
            default -> throw new IllegalArgumentException("Unknown material layer " + slot);
        };
    }

    public boolean textured() {
        for (int slot = 0; slot < TEXTURES; slot++) if (texture(slot) != null) return true;
        return false;
    }

    private static void unit(float value, String name) {
        if (!(value >= 0 && value <= 1)) throw new IllegalArgumentException("Expected " + name + " in [0, 1]");
    }

    private static void nonNegative(float value, String name) {
        if (!(value >= 0 && value < Float.POSITIVE_INFINITY)) throw new IllegalArgumentException("Expected a nonnegative " + name);
    }

    private static void finite(float value, String name) {
        if (!Float.isFinite(value)) throw new IllegalArgumentException("Expected a finite " + name);
    }
}
