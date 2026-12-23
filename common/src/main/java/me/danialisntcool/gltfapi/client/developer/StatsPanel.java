package me.danialisntcool.gltfapi.client.developer;

import me.danialisntcool.gltfapi.client.gltf.GltfInspection;
import me.danialisntcool.gltfapi.client.gltf.GltfModelManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class StatsPanel {
    private record Line(String label, String value, int color) {
    }

    private StatsPanel() {
    }

    static void draw(GuiGraphics graphics, LiveStats.Sample sample, boolean legend) {
        List<Line> lines = new ArrayList<>();
        if (sample != null) {
            add(lines, "stats.frame", String.format(Locale.ROOT, "%.2f ms", sample.frame()));
            add(lines, "stats.submit", String.format(Locale.ROOT, "%.2f ms", sample.submit()));
            add(lines, "stats.gpu", sample.gpu() < 0 ? Theme.text("unavailable").getString() : String.format(Locale.ROOT, "%.2f ms", sample.gpu()));
            add(lines, "stats.draws", Theme.count(sample.draws()));
            add(lines, "stats.triangles", Theme.count(sample.triangles()));
            add(lines, "stats.culled", Theme.count(sample.culled()));
            add(lines, "stats.occluded", Theme.count(sample.occluded()));
            add(lines, "totals.texture", Theme.bytes(GltfModelManager.getInstance().textureStats().residentBytes()));
        }
        if (legend) {
            var colors = GltfInspection.shownColors();
            for (var decision : GltfInspection.Decision.values()) {
                if (colors.contains(GltfInspection.color(decision))) lines.add(new Line(Theme.text("decision." + decision.name().toLowerCase(Locale.ROOT)).getString(), "", GltfInspection.color(decision)));
            }
            for (int level = 0; level < GltfInspection.LEVELS.length; level++) {
                if (colors.contains(GltfInspection.LEVELS[level])) lines.add(new Line(Theme.text(level == GltfInspection.LEVELS.length - 1 ? "decision.level.last" : "decision.level", level).getString(), "",
                        GltfInspection.LEVELS[level]));
            }
        }
        if (lines.isEmpty()) return;
        var font = Minecraft.getInstance().font;
        int width = 0;
        for (Line line : lines) width = Math.max(width, font.width(line.label) + (line.value.isEmpty() ? 0 : 10 + font.width(line.value)));
        width += 8;
        int left = graphics.guiWidth() - width - 4, top = 4;
        graphics.fill(left, top, left + width, top + lines.size() * 10 + 5, 0xD023272E);
        int y = top + 3;
        for (Line line : lines) {
            graphics.drawString(font, line.label, left + 4, y, line.color, false);
            if (!line.value.isEmpty()) graphics.drawString(font, line.value, left + width - 4 - font.width(line.value), y, Theme.TEXT, false);
            y += 10;
        }
    }

    private static void add(List<Line> lines, String key, String value) {
        lines.add(new Line(Theme.text(key).getString(), value, Theme.MUTED));
    }
}