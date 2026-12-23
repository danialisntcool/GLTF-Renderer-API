package me.danialisntcool.gltfapi.client.developer;

import me.danialisntcool.gltfapi.client.platform.PlainScreen;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import me.danialisntcool.gltfapi.api.client.GltfAnimationMask;
import me.danialisntcool.gltfapi.api.client.GltfAnimationPose;
import me.danialisntcool.gltfapi.api.client.GltfAppearance;
import me.danialisntcool.gltfapi.api.client.GltfRenderOptions;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport.Severity;
import me.danialisntcool.gltfapi.client.gltf.GltfChannel;
import me.danialisntcool.gltfapi.client.gltf.GltfInspection;
import me.danialisntcool.gltfapi.client.gltf.GltfLoadException;
import me.danialisntcool.gltfapi.client.gltf.GltfMaterial;
import me.danialisntcool.gltfapi.client.gltf.GltfModel;
import me.danialisntcool.gltfapi.client.gltf.GltfModelManager;
import me.danialisntcool.gltfapi.client.gltf.GltfPreview;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

final class InspectorScreen extends PlainScreen {
    private enum Tab { MODELS, MODEL, MATERIAL, NODES, CHECKS, STATS }

    private static final int BAR = 18, GAP = 2, NARROW = 420;
    private static final int[] SEVERITY = {Theme.BAD, Theme.WARNING, Theme.MUTED};
    private static ResourceLocation lastModel;

    private final GltfPreview preview = new GltfPreview();
    private final Playback playback = new Playback();
    private List<GltfInspection.Entry> entries = List.of();
    private int version = -1;
    private ResourceLocation selected = lastModel;
    private String search = "", namespace;
    private Tab tab = Tab.MODEL;
    private String scene, variant;
    private int material = -1, backdrop;
    private boolean framed;
    private GltfValidationReport report;
    private boolean checking;
    private int checkedVersion = -1;
    private String previewFailure;
    private Component status = Component.empty();
    private int statusColor = Theme.MUTED;
    private FlatButton currentTab;

    private void announce(String key, int color) {
        status = Theme.text(key);
        statusColor = color;
        minecraft.getNarrator().sayNow(status);
    }
    private long refreshed;

    private RowList models, details;
    private final List<AbstractWidget> playbackControls = new ArrayList<>();
    private FlatButton clipButton;
    private int listWidth, sideWidth, centerX, centerWidth;

    InspectorScreen() {
        super(Theme.text("title"));
    }

    private GltfModel model() {
        return selected == null ? null : GltfModelManager.getInstance().findModel(selected);
    }

    private GltfAnimationClip clip() {
        GltfModel model = model();
        return model == null || playback.clip == null ? null : model.animationClips().get(playback.clip);
    }

    private GltfRenderOptions options() {
        var options = GltfRenderOptions.DEFAULT;
        if (scene != null) options = options.withScene(scene);
        if (variant != null) options = options.withAppearance(GltfAppearance.DEFAULT.variant(variant));
        if (playback.clip == null) return options;
        // Unlike withAnimation, a pose shows the last key at the end of the clip instead of wrapping to the start.
        return options.withPose(new GltfAnimationPose(List.of(new GltfAnimationPose.Layer(GltfAnimationMask.ALL,
                List.of(new GltfAnimationPose.Sample(playback.clip, playback.time(), 1, true))))));
    }

    @Override
    protected void init() {
        boolean narrow = width < NARROW;
        listWidth = narrow ? 0 : Math.max(96, Math.min(190, width / 4));
        sideWidth = Math.max(130, Math.min(230, width * (narrow ? 45 : 31) / 100));
        centerX = listWidth == 0 ? 0 : listWidth + GAP;
        centerWidth = width - sideWidth - GAP - centerX;
        if (!narrow && tab == Tab.MODELS) tab = Tab.MODEL;
        if (narrow && selected == null) tab = Tab.MODELS;
        refreshEntries();

        int reload = 44;
        button(width - reload - 2, 2, reload, "reload", () -> false, this::reload).active = selected != null;
        if (listWidth > 0) addBrowser(0, BAR, listWidth, height - BAR);

        int timeline = 32;
        int toolbar = addToolbar(centerX, BAR + GAP, centerWidth);
        int viewY = BAR + toolbar + GAP;
        addRenderableWidget(new Viewport(centerX, viewY, centerWidth, height - viewY - timeline - GAP, preview, this::paintViewport,
                () -> playback.toggle(clip())));
        addTimeline(centerX, height - timeline, centerWidth);
        addTabs(width - sideWidth, narrow);
        fillDetails(false);
    }

    private FlatButton button(int x, int y, int buttonWidth, String key, BooleanSupplier pressed, Runnable action) {
        return button(x, y, buttonWidth, () -> Theme.text(key), Theme.text(key + ".tip"), pressed, action);
    }

    private FlatButton button(int x, int y, int buttonWidth, Supplier<Component> label, Component tip, BooleanSupplier pressed, Runnable action) {
        return addRenderableWidget(new FlatButton(x, y, buttonWidth, label, tip, pressed, action));
    }

    private int labelWidth(String key) {
        return font.width(Theme.text(key)) + 6;
    }

    private void addBrowser(int x, int y, int browserWidth, int browserHeight) {
        EditBox box = new EditBox(font, x + 3, y + 3, browserWidth - 6, 14, Theme.text("search"));
        box.setMaxLength(128);
        box.setHint(Theme.text("search").withStyle(style -> style.withColor(Theme.MUTED)));
        box.setValue(search);
        box.setResponder(value -> {
            search = value;
            fillModels(false);
        });
        addRenderableWidget(box);
        button(x + 2, y + 20, browserWidth - 4, () -> namespace == null ? Theme.text("namespace.all") : Component.literal(namespace),
                Theme.text("namespace.tip"), () -> namespace != null, this::nextNamespace);
        models = addRenderableWidget(new RowList(x, y + 37, browserWidth, browserHeight - 37, Theme.text("models"), Component.empty(), true));
        fillModels(false);
        models.revealSelected();
    }

    private int addToolbar(int x, int y, int available) {
        int left = x, top = y;
        for (Toggle toggle : new Toggle[]{
                new Toggle("wireframe", () -> preview.wireframe, () -> preview.wireframe = !preview.wireframe),
                new Toggle("skeleton", () -> preview.skeleton, () -> preview.skeleton = !preview.skeleton),
                new Toggle("rest", () -> preview.restBounds, () -> preview.restBounds = !preview.restBounds),
                new Toggle("posed", () -> preview.posedBounds, () -> preview.posedBounds = !preview.posedBounds),
                new Toggle("backdrop", () -> false, () -> backdrop = (backdrop + 1) % Theme.BACKDROPS.length),
                new Toggle("reset", () -> false, preview::resetView)}) {
            int size = labelWidth(toggle.key);
            if (left + size > x + available && left > x) {
                left = x;
                top += FlatButton.HEIGHT + GAP;
            }
            button(left, top, Math.min(size, available), toggle.key, toggle.on, toggle.action);
            left += size + GAP;
        }
        return top - y + FlatButton.HEIGHT + GAP;
    }

    private record Toggle(String key, BooleanSupplier on, Runnable action) {
    }

    private void addTimeline(int x, int y, int available) {
        int play = Math.max(labelWidth("play"), labelWidth("pause")), loop = labelWidth("loop");
        playbackControls.clear();
        playbackControls.add(button(x, y, play, () -> Theme.text(playback.playing ? "pause" : "play"), Theme.text("play.tip"), () -> playback.playing,
                () -> playback.toggle(clip())));
        playbackControls.add(button(x + play + GAP, y, 30, () -> Component.literal(new java.text.DecimalFormat("0.##x").format(Playback.SPEEDS[playback.speed])),
                Theme.text("speed.tip"), () -> false, () -> playback.speed = (playback.speed + 1) % Playback.SPEEDS.length));
        playbackControls.add(button(x + play + 30 + GAP * 2, y, loop, "loop", () -> playback.loop && clip() != null, () -> playback.loop = !playback.loop));
        int clipX = x + play + 30 + loop + GAP * 3;
        clipButton = button(clipX, y, Math.max(20, available - (clipX - x)), this::clipLabel, Theme.text("clip.tip"), () -> false, this::nextClip);
        playbackControls.add(addRenderableWidget(new Timeline(x, y + FlatButton.HEIGHT + GAP, available, 15, playback, this::clip)));
        updatePlaybackControls();
    }

    private void updatePlaybackControls() {
        boolean animated = clip() != null;
        for (AbstractWidget control : playbackControls) control.active = animated;
        clipButton.active = model() != null && !model().animationNames().isEmpty();
    }

    private Component clipLabel() {
        GltfModel model = model();
        if (model == null || model.animationNames().isEmpty()) return Theme.text("clip.none");
        GltfAnimationClip timing = clip();
        return timing == null ? Theme.text("clip.rest") : Component.literal(playback.clip
                + String.format(Locale.ROOT, "  %.2f / %.2f s", playback.time(), timing.durationSeconds()));
    }

    private void nextClip() {
        GltfModel model = model();
        if (model == null || model.animationNames().isEmpty()) return;
        List<String> names = model.animationNames();
        int next = playback.clip == null ? 0 : names.indexOf(playback.clip) + 1;
        playback.select(next < names.size() ? names.get(next) : null);
    }

    private void addTabs(int x, boolean narrow) {
        List<Tab> tabs = new ArrayList<>(List.of(Tab.values()));
        if (!narrow) tabs.remove(Tab.MODELS);
        int left = x, top = BAR + GAP;
        for (Tab choice : tabs) {
            String key = "tab." + choice.name().toLowerCase(Locale.ROOT);
            int size = labelWidth(key);
            if (left + size > width && left > x) {
                left = x;
                top += FlatButton.HEIGHT + GAP;
            }
            FlatButton created = button(left, top, size, () -> Theme.text(key), null, () -> tab == choice, () -> {
                tab = choice;
                rebuildWidgets();
                setFocused(currentTab);
            });
            if (tab == choice) currentTab = created;
            left += size + GAP;
        }
        top += FlatButton.HEIGHT + GAP;
        if (tab == Tab.MODELS) {
            addBrowser(x, top - GAP, sideWidth, height - top + GAP);
            details = null;
            return;
        }
        if (tab == Tab.CHECKS) {
            int half = (sideWidth - GAP) / 2;
            button(x, top, half, "check", () -> false, this::check).active = selected != null;
            button(x + half + GAP, top, half, "copy", () -> false, this::copyReport).active = selected != null;
            top += FlatButton.HEIGHT + GAP;
        }
        details = addRenderableWidget(new RowList(x, top, sideWidth, height - top, Theme.text("details"), Theme.text("choose"), false));
    }

    private void refreshEntries() {
        entries = GltfInspection.entries();
        version = GltfModelManager.getInstance().version();
        if (selected == null && !entries.isEmpty() && width >= NARROW) choose(entries.get(0).id());
        else if (selected != null) validateChoices();
    }

    // A reload can remove scenes, clips, materials or nodes that were selected before.
    private void validateChoices() {
        previewFailure = null;
        GltfModel model = model();
        if (model == null || !framed) {
            present(model);
            return;
        }
        if (scene != null && !model.sceneNames().contains(scene)) scene = null;
        if (variant != null && !model.variantNames().contains(variant)) variant = null;
        if (playback.clip != null && !model.animationNames().contains(playback.clip)) playback.select(null);
        if (preview.selectedNode >= model.nodeNames().size()) preview.selectedNode = -1;
        chooseMaterial(material < model.materialNames().size() ? material : -1);
    }

    private void choose(ResourceLocation id) {
        if (id.equals(selected) && previewFailure == null) return;
        selected = lastModel = id;
        preview.channel = GltfChannel.FINAL;
        report = null;
        previewFailure = null;
        status = Component.empty();
        present(model());
        if (details != null) fillDetails(false);
    }

    private void present(GltfModel model) {
        framed = model != null;
        scene = variant = null;
        preview.selectedNode = -1;
        if (framed) preview.frame(model);
        chooseMaterial(framed && model.materialNames().size() == 1 ? 0 : -1);
        playback.select(!framed || model.animationNames().isEmpty() ? null : model.animationNames().get(0));
    }

    private void chooseMaterial(int index) {
        GltfModel model = model();
        material = index;
        preview.material = index < 0 || model == null ? null : model.material(index).orElse(null);
    }

    private void nextNamespace() {
        List<String> names = entries.stream().map(entry -> entry.id().getNamespace()).distinct().sorted().toList();
        int next = namespace == null ? 0 : names.indexOf(namespace) + 1;
        namespace = next < names.size() ? names.get(next) : null;
        fillModels(false);
    }

    private void fillModels(boolean keep) {
        if (models == null) return;
        var rows = models.builder();
        String wanted = search.toLowerCase(Locale.ROOT).trim();
        int shown = 0;
        for (var entry : entries) {
            if (namespace != null && !entry.id().getNamespace().equals(namespace) || !entry.id().toString().contains(wanted)) continue;
            shown++;
            rows.item(shortName(entry.id()), entry.loaded() ? "" : Theme.text("failed").getString(), entry.loaded() ? Theme.TEXT : Theme.BAD, 0, true,
                    () -> entry.id().equals(selected), () -> choose(entry.id()));
        }
        if (shown == 0) {
            rows.gap().text(entries.isEmpty() ? Theme.text(GltfModelManager.getInstance().isLoading() ? "models.loading" : "models.none")
                    : Theme.text("models.nomatch"), Theme.MUTED, 0);
        }
        models.show(rows, keep);
    }

    private static String shortName(ResourceLocation id) {
        String path = id.getPath();
        return path.startsWith("models/gltf/") ? path.substring(12) : path;
    }

    private void fillDetails(boolean keep) {
        if (details == null) return;
        var rows = details.builder();
        GltfModel model = model();
        if (tab == Tab.STATS) {
            fillStats(rows);
        } else if (selected != null) {
            switch (tab) {
                case MODEL -> fillModel(rows, model);
                case MATERIAL -> fillMaterial(rows, model);
                case NODES -> fillNodes(rows, model);
                default -> fillChecks(rows);
            }
        }
        details.show(rows, keep);
    }

    private void failure(RowList.Builder rows) {
        rows.heading(Theme.text("failure"));
        rows.text(Component.literal(GltfModelManager.getInstance().getFailure(selected).map(GltfLoadException::reason)
                .orElseGet(() -> Theme.text("missing").getString())), Theme.BAD, 0);
        rows.text(Theme.text("failure.hint"), Theme.MUTED, 0);
    }

    private void fillModel(RowList.Builder rows, GltfModel model) {
        rows.heading(Component.literal(shortName(selected)));
        rows.value(Theme.text("namespace"), selected.getNamespace());
        minecraft.getResourceManager().getResource(selected).ifPresent(resource -> rows.value(Theme.text("pack"), resource.sourcePackId()));
        if (model == null) {
            rows.gap();
            failure(rows);
            return;
        }
        var statistics = model.statistics();
        var size = statistics.maximum().sub(statistics.minimum());
        rows.value(Theme.text("vertices"), Theme.count(statistics.vertices()));
        rows.value(Theme.text("triangles"), Theme.count(statistics.triangles()));
        rows.value(Theme.text("parts"), Theme.count(statistics.primitives()));
        rows.value(Theme.text("size"), String.format(Locale.ROOT, "%.2f x %.2f x %.2f", size.x, size.y, size.z));
        rows.gap().heading(Theme.text("scenes"));
        for (String name : model.sceneNames()) {
            rows.item(name, "", Theme.TEXT, 0, false, () -> name.equals(scene) || scene == null && name.equals(model.defaultSceneName()), () -> scene = name);
        }
        if (!model.variantNames().isEmpty()) {
            rows.gap().heading(Theme.text("variants"));
            rows.item(Theme.text("variant.default"), "", () -> variant == null, () -> variant = null);
            for (String name : model.variantNames()) rows.item(name, "", Theme.TEXT, 0, false, () -> name.equals(variant), () -> variant = name);
        }
        rows.gap().heading(Theme.text("animations"));
        if (model.animationNames().isEmpty()) rows.text(Theme.text("clip.none"), Theme.MUTED, 0);
        else rows.item(Theme.text("clip.rest"), "", () -> playback.clip == null, () -> playback.select(null));
        for (String name : model.animationNames()) {
            rows.item(name, String.format(Locale.ROOT, "%.2f s", model.animationClips().get(name).durationSeconds()), Theme.TEXT, 0, false,
                    () -> name.equals(playback.clip), () -> playback.select(name));
        }
        var memory = GltfInspection.memory(model);
        rows.gap().heading(Theme.text("memory"));
        rows.value(Theme.text("memory.geometry"), Theme.bytes(memory.geometry()));
        rows.value(Theme.text("memory.previews"), Theme.bytes(memory.previews()));
        rows.value(Theme.text("memory.details"), Theme.bytes(memory.details()));
        rows.value(Theme.text("memory.owned"), Theme.bytes(memory.owned()));
        if (memory.shared() > 0) rows.value(Theme.text("memory.shared", memory.shared()), Theme.bytes(memory.sharedTextures()));
        if (memory.reserved() > 0) rows.value(Theme.text("memory.reserved"), Theme.bytes(memory.reserved()));
        rows.text(Theme.text("memory.note"), Theme.MUTED, 0);
    }

    private void fillMaterial(RowList.Builder rows, GltfModel model) {
        if (model == null) {
            failure(rows);
            return;
        }
        rows.heading(Theme.text("materials"));
        rows.item(Theme.text("material.all"), "", () -> material < 0, () -> {
            chooseMaterial(-1);
            fillDetails(true);
        });
        for (int index = 0; index < model.materialNames().size(); index++) {
            int choice = index;
            boolean used = model.material(index).isPresent();
            rows.item(model.materialNames().get(index), used ? "" : Theme.text("material.unused").getString(), used ? Theme.TEXT : Theme.MUTED, 0, false,
                    () -> material == choice, () -> {
                        chooseMaterial(choice);
                        fillDetails(true);
                    });
        }
        GltfMaterial shown = preview.material;
        rows.gap().heading(Theme.text("channels"));
        for (GltfChannel channel : GltfChannel.values()) {
            String value = "";
            int color = Theme.TEXT;
            if (shown != null && channel != GltfChannel.FINAL) {
                var reading = channel.read(shown);
                value = channelValue(reading);
                if (reading.source() == GltfChannel.Source.OFF || reading.source() == GltfChannel.Source.UNUSED_MAP) color = Theme.MUTED;
            }
            rows.item(Component.translatable(channel.key()).getString(), value, color, 0, false, () -> preview.channel == channel, () -> {
                preview.channel = channel;
                fillDetails(true);
            });
        }
        if (preview.channel == GltfChannel.FINAL) return;
        rows.gap().heading(Component.translatable(preview.channel.key()));
        if (shown == null) {
            rows.text(Theme.text("channel.pick"), Theme.MUTED, 0);
            return;
        }
        describe(rows, preview.channel, shown);
    }

    private static String channelValue(GltfChannel.Reading reading) {
        return switch (reading.source()) {
            case MAP -> Theme.text("source.map", reading.value()).getString();
            case FACTOR -> reading.value();
            case MESH -> Theme.text("source.mesh").getString();
            case OFF, UNUSED_MAP -> Theme.text("source.off").getString();
        };
    }

    private void describe(RowList.Builder rows, GltfChannel channel, GltfMaterial shown) {
        var reading = channel.read(shown);
        String explanation = switch (channel) {
            case VERTEX_COLOR -> "explain.vertex_color";
            case UV -> "explain.uv";
            case NORMAL, CLEARCOAT_NORMAL -> reading.texture() == null && reading.source() == GltfChannel.Source.MESH ? "explain.normal" : null;
            case ALPHA -> reading.source() == GltfChannel.Source.OFF ? "explain.opaque" : null;
            case OCCLUSION -> reading.source() == GltfChannel.Source.OFF ? "explain.occlusion" : null;
            default -> null;
        };
        if (explanation == null) explanation = "explain." + reading.source().name().toLowerCase(Locale.ROOT);
        rows.text(Theme.text(explanation, reading.value()), Theme.TEXT, 0);
        var texture = reading.texture();
        if (texture == null) return;
        if (channel.component() != null) rows.text(Theme.text("channel.component", Theme.text("component." + channel.component())), Theme.MUTED, 0);
        var use = GltfInspection.textureUse(texture.texture());
        if (use == null) {
            rows.text(Theme.text("texture.external", texture.texture().toString()), Theme.WARNING, 0);
        } else {
            rows.value(Theme.text("texture.size"), use.sourceWidth() + " x " + use.sourceHeight());
            rows.value(Theme.text("texture.loaded"), use.width() + " x " + use.height(), use.width() < use.bestWidth() ? Theme.WARNING : Theme.TEXT);
            rows.value(Theme.text("texture.memory"), Theme.bytes(use.previewBytes() + use.detailBytes()));
        }
        rows.value(Theme.text("texture.uv"), "TEXCOORD_" + texture.textureCoordinate());
        if (texture.offsetX() != 0 || texture.offsetY() != 0 || texture.scaleX() != 1 || texture.scaleY() != 1 || texture.rotation() != 0) {
            rows.value(Theme.text("texture.transform"), String.format(Locale.ROOT, "%.2f, %.2f  x%.2f, %.2f  %.0f\u00b0", texture.offsetX(), texture.offsetY(),
                    texture.scaleX(), texture.scaleY(), Math.toDegrees(texture.rotation())));
        }
        rows.value(Theme.text("texture.name"), texture.texture().getPath());
    }

    private void fillNodes(RowList.Builder rows, GltfModel model) {
        if (model == null) {
            failure(rows);
            return;
        }
        rows.heading(Theme.text("nodes.count", model.nodeNames().size()));
        for (int index : GltfInspection.nodeOrder(model)) {
            var node = GltfInspection.node(model, index);
            String kind = node.joint() ? Theme.text("node.joint").getString() : node.mesh() ? Theme.text("node.mesh").getString() : "";
            rows.item(node.name(), kind, Theme.TEXT, Math.min(node.depth(), 10), false, () -> preview.selectedNode == index,
                    () -> preview.selectedNode = preview.selectedNode == index ? -1 : index);
        }
    }

    private void fillChecks(RowList.Builder rows) {
        if (report == null) {
            rows.gap().text(Theme.text(checking ? "check.running" : "check.start"), Theme.MUTED, 0);
            return;
        }
        rows.heading(Theme.text(report.loads() ? "check.loads" : "check.broken"));
        rows.value(Theme.text("errors"), Integer.toString(report.count(Severity.ERROR)), report.count(Severity.ERROR) > 0 ? Theme.BAD : Theme.GOOD);
        rows.value(Theme.text("warnings"), Integer.toString(report.count(Severity.WARNING)), report.count(Severity.WARNING) > 0 ? Theme.WARNING : Theme.GOOD);
        rows.value(Theme.text("notes"), Integer.toString(report.count(Severity.INFO)));
        if (report.issues().isEmpty()) rows.gap().text(Theme.text("check.clean"), Theme.GOOD, 0);
        for (var issue : report.issues()) {
            rows.gap();
            rows.text(Theme.text("severity." + issue.severity().name().toLowerCase(Locale.ROOT), issue.message()), SEVERITY[issue.severity().ordinal()], 0);
            if (!issue.path().isEmpty()) rows.text(Component.literal(issue.path()), Theme.ACCENT, 1);
            if (!issue.fix().isEmpty()) rows.text(Component.literal(issue.fix()), Theme.TEXT, 1);
        }
        if (report.omitted() > 0) rows.gap().text(Theme.text("check.omitted", report.omitted()), Theme.MUTED, 0);
    }

    private void fillStats(RowList.Builder rows) {
        rows.heading(Theme.text("overlays"));
        for (GltfDeveloper.Overlay overlay : GltfDeveloper.Overlay.values()) {
            rows.item(Theme.text("overlay." + overlay.name().toLowerCase(Locale.ROOT)), Theme.text(GltfDeveloper.shows(overlay) ? "on" : "off").getString(),
                    () -> GltfDeveloper.shows(overlay), () -> {
                        GltfDeveloper.toggle(overlay);
                        fillDetails(true);
                    });
        }
        rows.text(Theme.text("overlay.note"), Theme.MUTED, 0);
        rows.gap().heading(Theme.text("frame"));
        var sample = GltfDeveloper.stats();
        if (sample == null) {
            rows.text(Theme.text("stats.wait"), Theme.MUTED, 0);
        } else {
            rows.value(Theme.text("stats.frame"), String.format(Locale.ROOT, "%.2f ms", sample.frame()));
            rows.value(Theme.text("stats.slowest"), String.format(Locale.ROOT, "%.2f ms", sample.slowest()));
            rows.value(Theme.text("stats.submit"), String.format(Locale.ROOT, "%.2f ms", sample.submit()));
            rows.value(Theme.text("stats.gpu"), sample.gpu() < 0 ? Theme.text("unavailable").getString() : String.format(Locale.ROOT, "%.2f ms", sample.gpu()));
            rows.value(Theme.text("stats.draws"), Theme.count(sample.draws()));
            rows.value(Theme.text("stats.instanced"), Theme.count(sample.instanced()));
            rows.value(Theme.text("stats.triangles"), Theme.count(sample.triangles()));
            rows.value(Theme.text("stats.requests"), Theme.count(sample.requests()));
            rows.value(Theme.text("stats.culled"), Theme.count(sample.culled()));
            rows.value(Theme.text("stats.occluded"), Theme.count(sample.occluded()));
            rows.value(Theme.text("stats.parts"), Theme.count(sample.parts()));
            rows.value(Theme.text("stats.impostors"), Theme.count(sample.impostors()));
            rows.value(Theme.text("stats.uploads"), Theme.bytes((long) sample.uploads()));
            rows.text(Theme.text("stats.note"), Theme.MUTED, 0);
        }
        var totals = GltfInspection.totals();
        var textures = GltfModelManager.getInstance().textureStats();
        rows.gap().heading(Theme.text("totals"));
        rows.value(Theme.text("totals.models"), Theme.count(totals.models()));
        rows.value(Theme.text("totals.failed"), Theme.count(totals.failures()), totals.failures() > 0 ? Theme.BAD : Theme.TEXT);
        rows.value(Theme.text("memory.geometry"), Theme.bytes(totals.geometry()));
        rows.value(Theme.text("totals.textures", textures.uniqueTextures()), Theme.bytes(totals.textures()));
        rows.value(Theme.text("totals.budget"), textures.streaming() ? Theme.bytes(textures.budgetBytes()) : Theme.text("off").getString());
        rows.value(Theme.text("memory.reserved"), Theme.bytes(totals.reserved()));
        rows.value(Theme.text("totals.caches"), Theme.bytes(totals.caches()));
        rows.text(Theme.text("memory.note"), Theme.MUTED, 0);
    }

    private void reload() {
        if (selected == null || GltfModelManager.getInstance().isReloading(selected)) return;
        if (GltfModelManager.getInstance().isLoading()) {
            announce("reload.busy", Theme.WARNING);
            return;
        }
        ResourceLocation requested = selected;
        announce("reload.running", Theme.MUTED);
        GltfModelManager.getInstance().reloadModel(requested).thenAcceptAsync(result -> {
            if (!requested.equals(selected)) return;
            announce(result.successful() ? "reload.done" : "reload.failed", result.successful() ? Theme.GOOD : Theme.BAD);
            check();
        }, minecraft);
    }

    private void check() {
        if (selected == null) return;
        ResourceLocation requested = selected;
        checking = true;
        report = null;
        checkedVersion = GltfModelManager.getInstance().version();
        if (tab == Tab.CHECKS) fillDetails(false);
        GltfModelManager.getInstance().validate(requested).whenCompleteAsync((result, failure) -> {
            checking = false;
            if (!requested.equals(selected)) return;
            report = result;
            if (failure != null) LogUtils.getLogger().error("Could not check glTF model {}", requested, failure);
            if (tab == Tab.CHECKS) fillDetails(false);
        }, minecraft);
    }

    private void copyReport() {
        if (report == null) return;
        minecraft.keyboardHandler.setClipboard(report.text());
        announce("copied", Theme.GOOD);
    }

    @Override
    public void tick() {
        var manager = GltfModelManager.getInstance();
        if (version != manager.version()) {
            refreshEntries();
            fillModels(true);
            fillDetails(true);
        }
        if (tab == Tab.CHECKS && selected != null && !checking && (report == null || checkedVersion != manager.version())) check();
        long now = net.minecraft.Util.getMillis();
        if (now - refreshed > 500 && (tab == Tab.STATS || tab == Tab.MODEL || tab == Tab.MATERIAL)) {
            refreshed = now;
            fillDetails(true);
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(0, 0, width, height, Theme.PANEL);
        graphics.fill(0, BAR - 1, width, BAR, Theme.LINE);
        if (listWidth > 0) graphics.fill(listWidth, BAR, listWidth + 1, height, Theme.LINE);
        playback.update(clip());
        updatePlaybackControls();
        String name = title.getString();
        graphics.drawString(font, title, 6, 5, Theme.TEXT, false);
        int left = 6 + font.width(name) + 10, available = width - 54 - left;
        if (GltfModelManager.getInstance().isLoading()) graphics.drawString(font, Theme.clip(font, Theme.text("models.loading").getString(), available), left, 5, Theme.WARNING, false);
        else graphics.drawString(font, Theme.clip(font, status.getString(), available), left, 5, statusColor, false);
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    private void paintViewport(GuiGraphics graphics, int x, int y, int viewWidth, int viewHeight) {
        graphics.fill(x, y, x + viewWidth, y + viewHeight, Theme.BACKDROPS[backdrop]);
        GltfModel model = model();
        if (model == null || previewFailure != null) {
            message(graphics, x, y, viewWidth, viewHeight);
            return;
        }
        try {
            preview.draw(graphics, x, y, viewWidth, viewHeight, model, options());
        } catch (RuntimeException failure) {
            previewFailure = failure.getMessage() == null ? failure.getClass().getSimpleName() : failure.getMessage();
            LogUtils.getLogger().error("Could not preview glTF model {}", selected, failure);
            return;
        }
        thumbnail(graphics, x, y, viewWidth, viewHeight);
    }

    private void message(GuiGraphics graphics, int x, int y, int viewWidth, int viewHeight) {
        Component text;
        if (previewFailure != null) text = Theme.text("preview.failed", previewFailure);
        else if (GltfModelManager.getInstance().isLoading()) text = Theme.text("models.loading");
        else if (entries.isEmpty()) text = Theme.text("models.none");
        else if (selected == null) text = Theme.text("choose");
        else text = Theme.text("preview.invalid", shortName(selected));
        int color = backdrop == 1 ? 0xFF1B1E23 : Theme.TEXT;
        var lines = font.split(text, Math.max(40, viewWidth - 24));
        int top = y + Math.max(4, (viewHeight - lines.size() * 10) / 2);
        for (var line : lines) {
            graphics.drawString(font, line, x + (viewWidth - font.width(line)) / 2, top, color, false);
            top += 10;
        }
    }

    private void thumbnail(GuiGraphics graphics, int x, int y, int viewWidth, int viewHeight) {
        if (preview.material == null || preview.channel == GltfChannel.FINAL) return;
        var texture = preview.channel.read(preview.material).texture();
        if (texture == null) return;
        int size = Math.min(56, Math.min(viewWidth, viewHeight) / 3), left = x + viewWidth - size - 4, top = y + viewHeight - size - 4;
        graphics.fill(left - 1, top - 1, left + size + 1, top + size + 1, Theme.LINE);
        // Vanilla shaders expect stored colours, the preview reads linear light.
        minecraft.getTextureManager().getTexture(texture.texture()).setFilter(false, false);
        graphics.blit(texture.texture(), left, top, 0, 0, size, size, size, size);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        setDragging(false);
        boolean handled = false;
        for (var child : children()) handled |= child.mouseReleased(mouseX, mouseY, button);
        return handled;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        return getFocused() != null && isDragging() && getFocused().mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        boolean handled = super.mouseClicked(mouseX, mouseY, button);
        if (handled) setDragging(true);
        return handled;
    }

    @Override
    public boolean keyPressed(int key, int scan, int modifiers) {
        boolean control = hasControlDown() || (modifiers & InputConstants.MOD_CONTROL) != 0;
        if (key == InputConstants.KEY_F && control) {
            children().stream().filter(EditBox.class::isInstance).findFirst().ifPresent(this::setFocused);
            return true;
        }
        if (key == InputConstants.KEY_R && control) {
            reload();
            return true;
        }
        return super.keyPressed(key, scan, modifiers);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}