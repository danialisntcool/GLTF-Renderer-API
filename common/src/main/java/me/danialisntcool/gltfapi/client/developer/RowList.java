package me.danialisntcool.gltfapi.client.developer;

import me.danialisntcool.gltfapi.client.platform.ScrollableWidget;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.narration.NarratedElementType;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

final class RowList extends ScrollableWidget {
    static final int ROW = 12;
    private static final BooleanSupplier NEVER = () -> false;

    record Row(String label, String value, FormattedCharSequence line, int color, int indent, boolean heading, boolean keepEnd,
               BooleanSupplier selected, Runnable action) {
    }

    private final Font font = Minecraft.getInstance().font;
    private final boolean chooseOnMove;
    private final Component empty;
    private List<Row> rows = List.of();
    private double scroll;
    private int cursor = -1;
    private boolean draggingBar;

    // Moving through a browser list opens each entry. Lists with switches wait for Enter.
    RowList(int x, int y, int width, int height, Component title, Component empty, boolean chooseOnMove) {
        super(x, y, width, height, title);
        this.empty = empty;
        this.chooseOnMove = chooseOnMove;
    }

    final class Builder {
        private final List<Row> result = new ArrayList<>();

        Builder heading(Component text) {
            result.add(new Row(text.getString(), "", null, Theme.TEXT, 0, true, false, NEVER, null));
            return this;
        }

        Builder value(Component label, String value) {
            return value(label, value, Theme.TEXT);
        }

        Builder value(Component label, String value, int color) {
            result.add(new Row(label.getString(), value, null, color, 0, false, false, NEVER, null));
            return this;
        }

        Builder item(String label, String value, int color, int indent, boolean keepEnd, BooleanSupplier selected, Runnable action) {
            result.add(new Row(label, value, null, color, indent, false, keepEnd, selected, action));
            return this;
        }

        Builder item(Component label, String value, BooleanSupplier selected, Runnable action) {
            return item(label.getString(), value, Theme.TEXT, 0, false, selected, action);
        }

        Builder text(Component text, int color, int indent) {
            for (FormattedCharSequence line : font.split(text, width - 12 - indent * 6)) {
                result.add(new Row("", "", line, color, indent, false, false, NEVER, null));
            }
            return this;
        }

        Builder gap() {
            result.add(new Row("", "", null, 0, 0, false, false, NEVER, null));
            return this;
        }
    }

    Builder builder() {
        return new Builder();
    }

    void show(Builder builder, boolean keepPosition) {
        rows = builder.result;
        if (!keepPosition) {
            scroll = 0;
            cursor = -1;
        }
        cursor = Math.min(cursor, rows.size() - 1);
        clampScroll();
    }

    void revealSelected() {
        for (int index = 0; index < rows.size(); index++) {
            if (!rows.get(index).selected().getAsBoolean()) continue;
            cursor = index;
            reveal(index);
            return;
        }
    }

    private int limit() {
        return Math.max(0, rows.size() * ROW - height);
    }

    private void clampScroll() {
        scroll = Math.max(0, Math.min(limit(), scroll));
    }

    private void reveal(int index) {
        scroll = Math.max(index * ROW + ROW - height, Math.min(index * ROW, scroll));
        clampScroll();
    }

    private int rowAt(double mouseY) {
        int index = (int) ((mouseY - getY() + scroll) / ROW);
        return index >= 0 && index < rows.size() ? index : -1;
    }

    @Override
    protected void renderWidget(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        int left = getX(), top = getY(), right = left + width - (limit() > 0 ? 4 : 0);
        graphics.enableScissor(left, top, left + width, top + height);
        try {
            int first = (int) (scroll / ROW), last = Math.min(rows.size(), first + height / ROW + 2);
            int hovered = isMouseOver(mouseX, mouseY) ? rowAt(mouseY) : -1;
            for (int index = first; index < last; index++) {
                draw(graphics, rows.get(index), left, top + index * ROW - (int) scroll, right, index == hovered, isFocused() && index == cursor);
            }
            if (rows.isEmpty()) {
                int y = top + 6;
                for (var line : font.split(empty, width - 12)) {
                    graphics.drawString(font, line, left + 6, y, Theme.MUTED, false);
                    y += 10;
                }
            }
            if (limit() > 0) {
                int size = Math.max(12, height * height / (rows.size() * ROW)), y = top + (int) (scroll * (height - size) / limit());
                graphics.fill(left + width - 3, y, left + width, y + size, draggingBar ? Theme.ACCENT : Theme.LINE);
            }
        } finally {
            graphics.disableScissor();
        }
        if (isFocused()) graphics.renderOutline(left, top, width, height, Theme.ACCENT);
        int hovered = isMouseOver(mouseX, mouseY) ? rowAt(mouseY) : -1;
        if (hovered >= 0 && truncated(rows.get(hovered), right - left)) {
            Row row = rows.get(hovered);
            String full = row.value().isEmpty() ? row.label() : row.label() + "\n" + row.value();
            var minecraft = Minecraft.getInstance();
            if (minecraft.screen != null) {
                minecraft.screen.setTooltipForNextRenderPass(font.split(Component.literal(full), Math.max(120, minecraft.screen.width / 2)));
            }
        }
    }

    private boolean truncated(Row row, int width) {
        return row.line() == null && !row.label().isEmpty()
                && font.width(row.label()) + font.width(row.value()) + (row.value().isEmpty() ? 0 : 6) > width - 10 - row.indent() * 6;
    }

    private void draw(GuiGraphics graphics, Row row, int left, int y, int right, boolean hovered, boolean focused) {
        boolean chosen = row.selected().getAsBoolean();
        if (chosen) graphics.fill(left, y, right, y + ROW, Theme.SELECTED);
        else if (hovered && row.action() != null) graphics.fill(left, y, right, y + ROW, Theme.HOVER);
        if (focused && row.action() != null) graphics.renderOutline(left, y, right - left, ROW, Theme.ACCENT);
        int x = left + 5 + row.indent() * 6, available = right - x - 5;
        if (row.line() != null) {
            graphics.drawString(font, row.line(), x, y + 2, row.color(), false);
            return;
        }
        if (row.heading()) {
            graphics.fill(left + 5, y + ROW - 1, right - 5, y + ROW, Theme.LINE);
            graphics.drawString(font, Theme.clipStart(font, row.label(), available), x, y + 1, Theme.ACCENT, false);
            return;
        }
        int labelWidth = font.width(row.label()), valueWidth = font.width(row.value());
        if (!row.value().isEmpty() && labelWidth + valueWidth + 6 > available) {
            valueWidth = Math.min(valueWidth, Math.max(available / 2, available - labelWidth - 6));
            labelWidth = available - valueWidth - 6;
        }
        String label = row.keepEnd() ? Theme.clipStart(font, row.label(), Math.min(labelWidth, available)) : Theme.clip(font, row.label(), Math.min(labelWidth, available));
        graphics.drawString(font, label, x, y + 2, row.action() == null ? Theme.MUTED : chosen ? Theme.TEXT : row.color(), false);
        if (!row.value().isEmpty()) {
            String value = Theme.clip(font, row.value(), valueWidth);
            graphics.drawString(font, value, right - 5 - font.width(value), y + 2, row.action() == null ? row.color() : Theme.MUTED, false);
        }
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (!active || !visible || button != 0 || !isMouseOver(mouseX, mouseY)) return false;
        if (limit() > 0 && mouseX >= getX() + width - 5) {
            draggingBar = true;
            dragBar(mouseY);
            return true;
        }
        int index = rowAt(mouseY);
        if (index >= 0 && rows.get(index).action() != null) {
            cursor = index;
            playDownSound(Minecraft.getInstance().getSoundManager());
            rows.get(index).action().run();
        }
        return true;
    }

    private void dragBar(double mouseY) {
        scroll = (mouseY - getY()) / height * limit();
        clampScroll();
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (!draggingBar) return false;
        dragBar(mouseY);
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        boolean handled = draggingBar;
        draggingBar = false;
        return handled;
    }

    @Override
    protected boolean scroll(double mouseX, double mouseY, double amount) {
        if (!isMouseOver(mouseX, mouseY) || limit() == 0) return false;
        scroll -= amount * ROW * 3;
        clampScroll();
        return true;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        if (!isFocused()) return false;
        int page = Math.max(1, height / ROW - 1);
        switch (key) {
            case InputConstants.KEY_DOWN -> move(1);
            case InputConstants.KEY_UP -> move(-1);
            case InputConstants.KEY_PAGEDOWN -> scroll += page * ROW;
            case InputConstants.KEY_PAGEUP -> scroll -= page * ROW;
            case InputConstants.KEY_HOME -> scroll = 0;
            case InputConstants.KEY_END -> scroll = limit();
            case InputConstants.KEY_RETURN, InputConstants.KEY_NUMPADENTER, InputConstants.KEY_SPACE -> {
                if (cursor < 0 || rows.get(cursor).action() == null) return false;
                rows.get(cursor).action().run();
            }
            default -> {
                return false;
            }
        }
        clampScroll();
        return true;
    }

    private void move(int direction) {
        for (int index = cursor < 0 && direction < 0 ? rows.size() - 1 : cursor + direction; index >= 0 && index < rows.size(); index += direction) {
            if (rows.get(index).action() == null) continue;
            cursor = index;
            reveal(index);
            if (chooseOnMove) rows.get(index).action().run();
            return;
        }
        scroll += direction * ROW;
    }

    @Override
    protected void updateWidgetNarration(NarrationElementOutput output) {
        output.add(NarratedElementType.TITLE, getMessage());
        if (cursor >= 0 && cursor < rows.size()) output.add(NarratedElementType.POSITION, rows.get(cursor).label() + " " + rows.get(cursor).value());
    }
}