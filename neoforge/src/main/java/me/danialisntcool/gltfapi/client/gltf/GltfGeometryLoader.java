package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonObject;
import net.neoforged.neoforge.client.model.geometry.IGeometryLoader;

public final class GltfGeometryLoader implements IGeometryLoader<GltfUnbakedGeometry> {
    public static final GltfGeometryLoader INSTANCE = new GltfGeometryLoader();

    private GltfGeometryLoader() {
    }

    @Override
    public GltfUnbakedGeometry read(JsonObject json, JsonDeserializationContext context) {
        GltfModelJson values = GltfModelJson.read(json);
        return new GltfUnbakedGeometry(values.model(), values.texture(), values.shade());
    }
}
