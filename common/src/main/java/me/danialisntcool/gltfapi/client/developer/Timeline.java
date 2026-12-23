package me.danialisntcool.gltfapi.client.developer;

import com.mojang.blaze3d.platform.InputConstants;
import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;

import java.util.Locale;
import java.util.function.Supplier;

final class Timeline extends AbstractWidget {
    private final Playback playback;
    private final Supplier<GltfAnimationClip> clip;

    Timeline(int x, int y, int width, int height, Playback playback, Supplier<GltfAnimationClip> clip) {
        super(x, y, width, height, Theme.text("timeline"));
        this.playback = playback;
        this.clip = clip;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int left = getX(), top = getY(), bottom = top + height;
        graphics.fill(left, top, left + width, bottom, Theme.RAISED);
        GltfAnimationClip timing = clip.get();
        if (timing != null && timing.durationSeconds() > 0) {
            int track = width - 5, previous = -4;
            for (int index = 0; index < timing.keyframeCount(); index++) {
                int x = (int) (timing.keyframeTime(index) / timing.durationSeconds() * track);
                if (x < previous + 4) continue;
                graphics.fill(left + 2 + x, bottom - 4, left + 3 + x, bottom - 1, Theme.MUTED);
                previous = x;
            }
            int head = left + 2 + (int) (playback.time() / timing.durationSeconds() * track);
            graphics.fill(left + 2, top + 3, head, top + 5, Theme.SELECTED);
            graphics.fill(head, top, head + 1, bottom, Theme.TEXT);
            graphics.fill(head - 1, top, head + 2, top + 2, Theme.TEXT);
        }
        if (isFocused()) graphics.renderOutline(left, top, width, height, Theme.ACCENT);
    }

    private boolean scrub(double mouseX) {
        GltfAnimationClip timing = clip.get();
        if (timing == null) return false;
        playback.scrub((float) ((mouseX - getX() - 2) / (width - 5)) * timing.durationSeconds(), timing);
        return true;
    }

    @Override
    public void onClick(double mouseX, double mouseY) {
        scrub(mouseX);
    }

    @Override
    protected void onDrag(double mouseX, double mouseY, double dragX, double dragY) {
        scrub(mouseX);
    }

    @Override
    public void playDownSound(net.minecraft.client.sounds.SoundManager sounds) {
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        GltfAnimationClip timing = clip.get();
        if (timing == null || !isFocused()) return false;
        switch (key) {
            case InputConstants.KEY_LEFT -> playback.step(-1, timing);
            case InputConstants.KEY_RIGHT -> playback.step(1, timing);
            case InputConstants.KEY_HOME -> playback.scrub(0, timing);
            case InputConstants.KEY_END -> playback.scrub(timing.durationSeconds(), timing);
            case InputConstants.KEY_SPACE -> playback.toggle(timing);
            default -> {
                return false;
            }
        }
        return true;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, getMessage());
        output.add(NarratedElementType.POSITION, String.format(Locale.ROOT, "%.2f", playback.time()));
    }
}