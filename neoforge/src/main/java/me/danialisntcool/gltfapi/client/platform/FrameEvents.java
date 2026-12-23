package me.danialisntcool.gltfapi.client.platform;

import net.minecraft.client.gui.GuiGraphics;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.common.NeoForge;

import java.util.IdentityHashMap;
import java.util.Map;

public final class FrameEvents {
    public interface Listener {
        void tick();

        void beginFrame();

        void levelDrawn();

        void hudDrawn(GuiGraphics graphics);
    }

    private static final Map<Listener, Bridge> BRIDGES = new IdentityHashMap<>();

    private FrameEvents() {
    }

    public static void register(Listener listener) {
        NeoForge.EVENT_BUS.register(BRIDGES.computeIfAbsent(listener, Bridge::new));
    }

    public static void unregister(Listener listener) {
        Bridge bridge = BRIDGES.remove(listener);
        if (bridge != null) NeoForge.EVENT_BUS.unregister(bridge);
    }

    public record Bridge(Listener listener) {
        @SubscribeEvent
        public void tick(ClientTickEvent.Post event) {
            listener.tick();
        }

        @SubscribeEvent
        public void frame(RenderFrameEvent.Pre event) {
            listener.beginFrame();
        }

        @SubscribeEvent
        public void level(RenderLevelStageEvent event) {
            if (event.getStage() == RenderLevelStageEvent.Stage.AFTER_LEVEL) listener.levelDrawn();
        }

        @SubscribeEvent
        public void hud(RenderGuiEvent.Post event) {
            listener.hudDrawn(event.getGuiGraphics());
        }
    }
}
