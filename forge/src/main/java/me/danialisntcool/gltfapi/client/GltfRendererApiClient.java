package me.danialisntcool.gltfapi.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.api.client.render.GltfItemModels;
import me.danialisntcool.gltfapi.client.benchmark.GltfBenchmark;
import me.danialisntcool.gltfapi.client.benchmark.GltfSceneProfiler;
import me.danialisntcool.gltfapi.client.developer.GltfDeveloper;
import me.danialisntcool.gltfapi.client.gltf.GltfGeometryLoader;
import me.danialisntcool.gltfapi.client.gltf.GltfModelManager;
import me.danialisntcool.gltfapi.client.gltf.GltfBakedGeometry;
import me.danialisntcool.gltfapi.client.gltf.GltfWorldQueue;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import me.danialisntcool.gltfapi.client.test.TestCharacterRenderer;
import me.danialisntcool.gltfapi.test.TestContent;
import net.minecraft.client.Minecraft;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.ModelEvent;
import net.minecraftforge.client.event.RegisterClientCommandsEvent;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.event.RegisterShadersEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent.Stage;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.config.ModConfigEvent;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;
import net.minecraftforge.fml.event.lifecycle.FMLConstructModEvent;
import org.joml.Matrix4f;
import org.slf4j.Logger;

@Mod.EventBusSubscriber(modid = GltfRendererApi.MOD_ID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class GltfRendererApiClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final GltfBenchmark BENCHMARK = new GltfBenchmark();
    private static final GltfSceneProfiler PROFILER = new GltfSceneProfiler();

    private GltfRendererApiClient() {
    }

    @SubscribeEvent
    public static void registerConfig(FMLConstructModEvent event) {
        ModLoadingContext.get().registerConfig(ModConfig.Type.CLIENT, GltfClientConfig.SPEC);
    }

    @SubscribeEvent
    public static void initialize(FMLClientSetupEvent event) {
        MinecraftForge.EVENT_BUS.register(Game.class);
        event.enqueueWork(GltfDeveloper::applyConfig);
        LOGGER.info("glTF Renderer API client initialized. Support: {}", GltfRendererApi.SUPPORT_URL);
    }

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        event.register(GltfDeveloper.openKey());
    }

    @SubscribeEvent
    public static void configChanged(ModConfigEvent.Reloading event) {
        if (event.getConfig().getSpec() == GltfClientConfig.SPEC) Minecraft.getInstance().execute(GltfDeveloper::applyConfig);
    }

    @SubscribeEvent
    public static void registerGeometryLoaders(ModelEvent.RegisterGeometryLoaders event) {
        GltfBakedGeometry.release();
        event.register("gltf", GltfGeometryLoader.INSTANCE);
    }

    @SubscribeEvent
    public static void registerAdditionalModels(ModelEvent.RegisterAdditional event) {
        GltfItemModels.registerAdditional(event);
    }

    @SubscribeEvent
    public static void replaceItemModels(ModelEvent.ModifyBakingResult event) {
        GltfItemModels.apply(event);
        GltfBakedGeometry.release();
    }

    @SubscribeEvent
    public static void registerReloadListeners(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener(GltfModelManager.getInstance());
    }

    @SubscribeEvent
    public static void registerShaders(RegisterShadersEvent event) {
        GltfShaders.register(event.getResourceProvider(), event::registerShader);
    }

    @SubscribeEvent
    public static void registerEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(TestContent.TEST_CHARACTER.get(), TestCharacterRenderer::new);
    }

    public static final class Game {
        private Game() {
        }

        @SubscribeEvent
        public static void registerCommands(RegisterClientCommandsEvent event) {
            GltfDeveloper.registerCommands(event.getDispatcher());
            BENCHMARK.registerCommands(event.getDispatcher());
            PROFILER.registerCommands(event.getDispatcher());
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void beginFrame(TickEvent.RenderTickEvent event) {
            if (event.phase == TickEvent.Phase.START) PROFILER.beginFrame();
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void beginStage(RenderLevelStageEvent event) {
            if (event.getStage() == Stage.AFTER_SKY) {
                GltfWorldQueue.beginLevel(new Matrix4f(RenderSystem.getModelViewMatrix()).mul(event.getPoseStack().last().pose()),
                        event.getCamera().getPosition());
            } else if (event.getStage() == Stage.AFTER_CUTOUT_BLOCKS) {
                GltfWorldQueue.terrainDrawn(event.getProjectionMatrix());
            } else if (event.getStage() == Stage.AFTER_ENTITIES) {
                BENCHMARK.render(event.getPoseStack(), event.getCamera());
            }
        }

        // Runs last, so models that other mods submit in the same stage are part of it.
        @SubscribeEvent(priority = EventPriority.LOWEST)
        public static void endStage(RenderLevelStageEvent event) {
            Stage stage = event.getStage();
            GltfWorldQueue.finished(stage == Stage.AFTER_ENTITIES ? GltfWorldQueue.Stage.ENTITIES
                    : stage == Stage.AFTER_BLOCK_ENTITIES ? GltfWorldQueue.Stage.BLOCK_ENTITIES
                    : stage == Stage.AFTER_PARTICLES ? GltfWorldQueue.Stage.PARTICLES
                    : stage == Stage.AFTER_LEVEL ? GltfWorldQueue.Stage.LEVEL : GltfWorldQueue.Stage.OTHER);
        }
    }
}
