package me.danialisntcool.gltfapi.client;

import me.danialisntcool.gltfapi.api.client.GltfRenderMode;
import ${config_package}.${config_class};

public final class GltfClientConfig {
    public static final ${config_class} SPEC;
    public static final ${config_class}.EnumValue<GltfRenderMode> RENDER_MODE;
    public static final ${config_class}.BooleanValue TEXTURE_STREAMING;
    public static final ${config_class}.EnumValue<BudgetMode> TEXTURE_BUDGET_MODE;
    public static final ${config_class}.IntValue MANUAL_TEXTURE_BUDGET;
    public static final ${config_class}.IntValue MAX_TEXTURE_RESOLUTION;
    public static final ${config_class}.IntValue TEXTURE_UPLOAD_KIB;
    public static final ${config_class}.DoubleValue FULL_DETAIL_DISTANCE;
    public static final ${config_class}.IntValue TEXTURE_IDLE_SECONDS;
    public static final ${config_class}.BooleanValue ICON_CACHE;
    public static final ${config_class}.BooleanValue WORLD_BATCHING;
    public static final ${config_class}.BooleanValue MERGE_PARTS;
    public static final ${config_class}.DoubleValue MODEL_RENDER_DISTANCE;
    public static final ${config_class}.BooleanValue SHADER_GEOMETRY_CACHE;
    public static final ${config_class}.BooleanValue GPU_DEFORMATION;
    public static final ${config_class}.BooleanValue PACK_INSTANCING;
    public static final ${config_class}.BooleanValue ADAPTIVE_ANIMATION;
    public static final ${config_class}.EnumValue<ShaderMaterialFormat> SHADER_MATERIAL_FORMAT;
    public static final ${config_class}.EnumValue<TransmissionQuality> TRANSMISSION_QUALITY;
    public static final ${config_class}.BooleanValue NODE_CULLING;
    public static final ${config_class}.BooleanValue OCCLUSION_CULLING;
    public static final ${config_class}.DoubleValue SHADOW_RENDER_DISTANCE;
    public static final ${config_class}.IntValue SHADOW_LOD_BIAS;
    public static final ${config_class}.BooleanValue IMPOSTORS;
    public static final ${config_class}.IntValue IMPOSTOR_PIXELS;
    public static final ${config_class}.BooleanValue DEVELOPER_MODE;

    static {
        ${config_class}.Builder builder = new ${config_class}.Builder();
        RENDER_MODE = builder.comment("AUTO draws models from GPU memory. Shader packs always use vanilla vertex buffers.",
                "BUFFERED uses vanilla vertex buffers everywhere. It is slower and can help with incompatible mods.")
                .defineEnum("renderMode", GltfRenderMode.AUTO);
        ICON_CACHE = builder.comment("Keep pictures of static inventory items instead of drawing their models every frame.")
                .define("inventoryIconCache", true);
        WORLD_BATCHING = builder.comment("Draw equal models in the world together.").define("worldBatching", true);
        MERGE_PARTS = builder.comment("Draw the parts of a model that share a material as one mesh.").define("mergeParts", true);
        MODEL_RENDER_DISTANCE = builder.comment("Range in blocks for models drawn through the world queue. 0 means no limit.")
                .defineInRange("modelRenderDistance", 0.0, 0.0, 4096.0);
        SHADER_GEOMETRY_CACHE = builder.comment("Keep model geometry in GPU memory while a shader pack is active.")
                .define("shaderGeometryCache", true);
        GPU_DEFORMATION = builder.comment("Use compute shaders for compatible cached shader-pack geometry on OpenGL 4.3+.")
                .define("gpuDeformation", true);
        PACK_INSTANCING = builder.comment("Draw equal models together while a shader pack is active. Needs shaderGeometryCache.").define("shaderPackInstancing", true);
        ADAPTIVE_ANIMATION = builder.comment("Reduce animation sampling for small on-screen entities using the default renderer.")
                .define("adaptiveAnimation", false);
        SHADER_MATERIAL_FORMAT = builder.comment("Layout of the normal and specular maps handed to shader packs.",
                "Most current packs read LAB_PBR. DISABLED passes only the base color.")
                .defineEnum("shaderMaterialFormat", ShaderMaterialFormat.LAB_PBR);
        TRANSMISSION_QUALITY = builder.comment("FULL refracts a full-resolution copy of the scene through glass materials.",
                "HALF copies at half resolution. BLENDED skips the copy and uses ordinary transparency.")
                .defineEnum("transmissionQuality", TransmissionQuality.FULL);
        builder.push("visibility");
        NODE_CULLING = builder.comment("Skip parts of a model that lie outside the camera view.").define("nodeCulling", true);
        OCCLUSION_CULLING = builder.comment("Skip models hidden behind terrain, using terrain depth from the last few frames.",
                "A model can appear a few frames late when a block that hid it is removed.").define("occlusionCulling", true);
        SHADOW_RENDER_DISTANCE = builder.comment("Range in blocks for models in shader-pack shadow maps. 0 follows the pack.")
                .defineInRange("shadowRenderDistance", 0.0, 0.0, 4096.0);
        SHADOW_LOD_BIAS = builder.comment("Extra detail levels to drop in shadow maps for screen-space LOD models.")
                .defineInRange("shadowLodBias", 0, 0, 8);
        IMPOSTORS = builder.comment("Draw tiny static models as cached pictures. Slightly less accurate, much cheaper in large scenes.",
                "Ignored while a shader pack is active.").define("impostors", false);
        IMPOSTOR_PIXELS = builder.comment("Models smaller than this on screen may use a picture.")
                .defineInRange("impostorPixels", 24, 4, 64);
        builder.pop();
        builder.comment("Model texture settings take effect on resource reload (F3 + T).").push("textures");
        TEXTURE_STREAMING = builder.comment("Start with small previews, then load detail for visible models.")
                .define("streaming", true);
        TEXTURE_BUDGET_MODE = builder.comment("AUTO adapts to available GPU memory when reported, with a conservative fallback.",
                "MANUAL uses the fixed limit below. Both modes require streaming.")
                .defineEnum("budgetMode", BudgetMode.AUTO);
        MANUAL_TEXTURE_BUDGET = builder.comment("MANUAL budget in MiB including previews and pending detail uploads.",
                "Excludes shader-pack copies, external textures, geometry and driver overhead.")
                .defineInRange("manualBudgetMiB", 256, 16, 16384);
        MAX_TEXTURE_RESOLUTION = builder.comment("Maximum edge in pixels, rounded down to a mip level. 0 keeps original size.")
                .defineInRange("maxResolution", 0, 0, 32768);
        TEXTURE_UPLOAD_KIB = builder.comment("Maximum streamed pixel data submitted per frame in KiB.")
                .defineInRange("uploadKiBPerFrame", 4096, 256, 65536);
        FULL_DETAIL_DISTANCE = builder.comment("Range in blocks for the best mip. Each doubling drops one level.")
                .defineInRange("fullDetailDistance", 16.0, 1.0, 4096.0);
        TEXTURE_IDLE_SECONDS = builder.comment("Seconds without a draw before releasing high detail.")
                .defineInRange("idleSeconds", 30, 1, 3600);
        builder.pop();
        DEVELOPER_MODE = builder.comment("Tools for mod and pack authors: model inspector, overlays and live statistics.",
                "Same as /gltf developer on.").define("developerMode", false);
        SPEC = builder.build();
    }

    private GltfClientConfig() {
    }

    public enum BudgetMode {
        AUTO,
        MANUAL
    }

    public enum TransmissionQuality {
        FULL,
        HALF,
        BLENDED
    }

    public enum ShaderMaterialFormat {
        LAB_PBR,
        OLD_PBR,
        DISABLED
    }
}
