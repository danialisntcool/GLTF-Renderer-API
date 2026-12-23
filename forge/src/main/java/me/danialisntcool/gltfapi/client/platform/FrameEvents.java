package me.danialisntcool.gltfapi.client.platform;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraftforge.client.event.RenderGuiEvent;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;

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
        MinecraftForge.EVENT_BUS.register(BRIDGES.computeIfAbsent(listener, Bridge::new));
    }

    public static void unregister(Listener listener) {
        Bridge bridge = BRIDGES.remove(listener);
        if (bridge != null) MinecraftForge.EVENT_BUS.unregister(bridge);
    }

    public record Bridge(Listener listener) {
        @SubscribeEvent
        public void tick(TickEvent.ClientTickEvent event) {
            if (event.phase == TickEvent.Phase.END) listener.tick();
        }

        @SubscribeEvent
        public void frame(TickEvent.RenderTickEvent event) {
            if (event.phase == TickEvent.Phase.START) listener.beginFrame();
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
