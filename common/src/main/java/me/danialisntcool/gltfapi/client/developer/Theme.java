package me.danialisntcool.gltfapi.client.developer;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.Locale;

final class Theme {
    static final int PANEL = 0xFF23272E, RAISED = 0xFF2F353E, HOVER = 0xFF3B434F, SELECTED = 0xFF34557A, LINE = 0xFF3B424D;
    static final int TEXT = 0xFFE8EAED, MUTED = 0xFFA3ACB8, ACCENT = 0xFF7FB4E6;
    static final int GOOD = 0xFF7BC47F, WARNING = 0xFFE6B450, BAD = 0xFFEF8A8A;
    // Mid grey shows both dark and bright materials without tinting them.
    static final int[] BACKDROPS = {0xFF5C6066, 0xFFC9CCD1, 0xFF1B1E23};

    private Theme() {
    }

    static MutableComponent text(String key, Object... values) {
        return Component.translatable("gltf_renderer_api.inspector." + key, values);
    }

    static String clip(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        int available = width - font.width("…");
        return available <= 0 ? "" : font.plainSubstrByWidth(text, available) + "…";
    }

    // Keeps the end, because long paths differ in their file name.
    static String clipStart(Font font, String text, int width) {
        if (font.width(text) <= width) return text;
        int available = width - font.width("…");
        return available <= 0 ? "" : "…" + font.plainSubstrByWidth(text, available, true);
    }

    static String bytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        return bytes < 1 << 20 ? String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0) : String.format(Locale.ROOT, "%.1f MiB", bytes / 1048576.0);
    }

    static String count(double value) {
        return value >= 100 || value == Math.rint(value) ? String.format(Locale.ROOT, "%,.0f", value) : String.format(Locale.ROOT, "%.1f", value);
    }
}