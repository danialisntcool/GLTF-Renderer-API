package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.inventory.InventoryMenu;

public record GltfModelJson(ResourceLocation model, String texture, boolean shade) {
    public static GltfModelJson read(JsonObject json) {
        if (!json.has("model")) throw new JsonParseException("glTF model JSON requires a model resource location");
        ResourceLocation model = ResourceLocation.tryParse(json.get("model").getAsString());
        if (model == null) throw new JsonParseException("Invalid glTF model resource location");
        return new GltfModelJson(model, json.has("texture") ? json.get("texture").getAsString() : "particle",
                !json.has("shade") || json.get("shade").getAsBoolean());
    }

    public net.minecraft.client.resources.model.Material directTexture() {
        ResourceLocation direct = ResourceLocation.tryParse(texture);
        if (direct == null) throw new IllegalArgumentException("Unknown glTF baked-model texture " + texture);
        return new net.minecraft.client.resources.model.Material(InventoryMenu.BLOCK_ATLAS, direct);
    }
}
