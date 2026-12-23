package me.danialisntcool.gltfapi.api.client.render;

import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class GltfItemModelsTest {
    @Test
    void aLateRegistrationNeverBreaksResourceLoading() throws Exception {
        net.minecraft.SharedConstants.tryDetectVersion();
        var bootstrap = net.minecraft.server.Bootstrap.class.getDeclaredField("isBootstrapped");
        bootstrap.setAccessible(true);
        bootstrap.setBoolean(null, true);
        Class.forName("net.minecraft.core.registries.BuiltInRegistries");
        var baked = (BakedModel) Proxy.newProxyInstance(BakedModel.class.getClassLoader(), new Class<?>[]{BakedModel.class}, (proxy, method, args) -> null);
        var early = ResourceLocation.fromNamespaceAndPath("test", "early");
        var late = ResourceLocation.fromNamespaceAndPath("test", "late");
        GltfItemModels.register(early, early.withPrefix("item/"));
        GltfItemModels.register(late, late.withPrefix("item/"));
        Map<ModelResourceLocation, BakedModel> models = new HashMap<>(Map.of(ModelResourceLocation.standalone(early.withPrefix("item/")), baked));
        assertDoesNotThrow(() -> GltfItemModels.apply(models));
        assertSame(baked, models.get(ModelResourceLocation.inventory(early)));
        assertFalse(models.containsKey(ModelResourceLocation.inventory(late)));
        assertThrows(IllegalStateException.class, () -> GltfItemModels.register(early, late));
    }
}
