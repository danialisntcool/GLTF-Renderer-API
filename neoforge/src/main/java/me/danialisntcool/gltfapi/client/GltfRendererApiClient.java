package me.danialisntcool.gltfapi.client;

import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.GltfRendererApi;
import me.danialisntcool.gltfapi.api.client.render.GltfItemModels;
import me.danialisntcool.gltfapi.client.benchmark.GltfBenchmark;
import me.danialisntcool.gltfapi.client.benchmark.GltfSceneProfiler;
import me.danialisntcool.gltfapi.client.developer.GltfDeveloper;
import me.danialisntcool.gltfapi.client.gltf.GltfBakedGeometry;
import me.danialisntcool.gltfapi.client.gltf.GltfGeometryLoader;
import me.danialisntcool.gltfapi.client.gltf.GltfModelManager;
import me.danialisntcool.gltfapi.client.gltf.GltfWorldQueue;
import me.danialisntcool.gltfapi.client.render.GltfShaders;
import me.danialisntcool.gltfapi.client.test.TestCharacterRenderer;
import me.danialisntcool.gltfapi.test.TestContent;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RegisterShadersEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage;
import net.neoforged.neoforge.common.NeoForge;
import org.slf4j.Logger;

@Mod(value = GltfRendererApi.MOD_ID, dist = Dist.CLIENT)
public final class GltfRendererApiClient {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final GltfBenchmark BENCHMARK = new GltfBenchmark();
    private static final GltfSceneProfiler PROFILER = new GltfSceneProfiler();

    public GltfRendererApiClient(IEventBus modEventBus, ModContainer container) {
        container.registerConfig(ModConfig.Type.CLIENT, GltfClientConfig.SPEC);
        modEventBus.register(GltfRendererApiClient.class);
        NeoForge.EVENT_BUS.register(Game.class);
    }

    @SubscribeEvent
    public static void initialize(FMLClientSetupEvent event) {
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
        event.register(ResourceLocation.fromNamespaceAndPath(GltfRendererApi.MOD_ID, "gltf"), GltfGeometryLoader.INSTANCE);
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
        public static void beginFrame(RenderFrameEvent.Pre event) {
            PROFILER.beginFrame();
        }

        @SubscribeEvent(priority = EventPriority.HIGHEST)
        public static void beginStage(RenderLevelStageEvent event) {
            if (event.getStage() == Stage.AFTER_SKY) {
                GltfWorldQueue.beginLevel(event.getModelViewMatrix(), event.getCamera().getPosition());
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
