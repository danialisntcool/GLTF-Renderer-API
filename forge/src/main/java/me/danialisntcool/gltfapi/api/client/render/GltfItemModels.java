package me.danialisntcool.gltfapi.api.client.render;

import com.mojang.logging.LogUtils;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import net.minecraftforge.client.event.ModelEvent;
import org.slf4j.Logger;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

public final class GltfItemModels {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<ResourceLocation, ResourceLocation> REPLACEMENTS = new ConcurrentHashMap<>();
    private static volatile boolean baked;

    private GltfItemModels() {
    }

    public static void register(ResourceLocation item, ResourceLocation modelJson) {
        Objects.requireNonNull(item);
        Objects.requireNonNull(modelJson);
        ResourceLocation previous = REPLACEMENTS.putIfAbsent(item, modelJson);
        if (previous != null && !previous.equals(modelJson)) {
            throw new IllegalStateException("An item model replacement is already registered for " + item);
        }
        if (previous == null && baked) late(item);
    }

    private static void late(ResourceLocation item) {
        LOGGER.warn("The model of {} was registered after item models were baked, so it appears after the next resource reload. "
                + "Register it in the constructor of your mod", item);
    }

    public static void registerAdditional(ModelEvent.RegisterAdditional event) {
        REPLACEMENTS.values().forEach(event::register);
    }

    public static void apply(ModelEvent.ModifyBakingResult event) {
        apply(event.getModels());
    }

    // Client setup runs beside the first bake, so an entry can appear too late for this one.
    static void apply(Map<ResourceLocation, BakedModel> models) {
        baked = true;
        REPLACEMENTS.forEach((item, replacement) -> {
            BakedModel model = models.get(replacement);
            if (model == null) late(item);
            else models.put(new ModelResourceLocation(item, "inventory"), model);
        });
    }
}
