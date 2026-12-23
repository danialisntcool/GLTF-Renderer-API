package me.danialisntcool.gltfapi.test;

import me.danialisntcool.gltfapi.GltfRendererApi;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.common.DeferredSpawnEggItem;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class TestContent {
    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES = DeferredRegister.create(Registries.ENTITY_TYPE, GltfRendererApi.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(GltfRendererApi.MOD_ID);
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(GltfRendererApi.MOD_ID);
    public static final DeferredHolder<EntityType<?>, EntityType<TestCharacter>> TEST_CHARACTER = ENTITY_TYPES.register(
            "test_character",
            () -> EntityType.Builder.of(TestCharacter::new, MobCategory.CREATURE)
                    .sized(0.6F, 1.8F)
                    .clientTrackingRange(10)
                    .build(GltfRendererApi.MOD_ID + ":test_character"));
    public static final DeferredItem<Item> TEST_CHARACTER_SPAWN_EGG = ITEMS.register(
            "test_character_spawn_egg",
            () -> new DeferredSpawnEggItem(TEST_CHARACTER, 0x55AEDD, 0x17243A, new Item.Properties()));
    public static final DeferredBlock<Block> TEST_STATIC_BLOCK = BLOCKS.registerSimpleBlock(
            "test_static_block", BlockBehaviour.Properties.of().mapColor(MapColor.STONE).strength(1.5F));
    public static final DeferredItem<BlockItem> TEST_STATIC_BLOCK_ITEM = ITEMS.registerSimpleBlockItem(TEST_STATIC_BLOCK);

    private TestContent() {
    }

    public static void register(IEventBus modEventBus) {
        ENTITY_TYPES.register(modEventBus);
        BLOCKS.register(modEventBus);
        ITEMS.register(modEventBus);
    }
}
