package me.danialisntcool.gltfapi;

import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.generated.ModMetadata;
import me.danialisntcool.gltfapi.test.TestCharacter;
import me.danialisntcool.gltfapi.test.TestContent;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.CrashReportCallables;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import org.slf4j.Logger;

@Mod(GltfRendererApi.MOD_ID)
public final class GltfRendererApi {
    public static final String MOD_ID = ModMetadata.MOD_ID;
    public static final String SUPPORT_URL = ModMetadata.SUPPORT_URL;
    private static final Logger LOGGER = LogUtils.getLogger();

    public GltfRendererApi(IEventBus modEventBus) {
        CrashReportCallables.registerCrashCallable("glTF Renderer API Support", () -> SUPPORT_URL);
        LOGGER.info("Initializing {} {}. Support: {}", ModMetadata.MOD_NAME, ModMetadata.MOD_VERSION, SUPPORT_URL);
        TestContent.register(modEventBus);
        modEventBus.addListener(this::createEntityAttributes);
        modEventBus.addListener(this::buildCreativeTab);
    }

    private void createEntityAttributes(EntityAttributeCreationEvent event) {
        event.put(TestContent.TEST_CHARACTER.get(), TestCharacter.createAttributes().build());
    }

    private void buildCreativeTab(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.SPAWN_EGGS) event.accept(TestContent.TEST_CHARACTER_SPAWN_EGG);
        if (event.getTabKey() == CreativeModeTabs.BUILDING_BLOCKS) event.accept(TestContent.TEST_STATIC_BLOCK_ITEM);
    }
}
