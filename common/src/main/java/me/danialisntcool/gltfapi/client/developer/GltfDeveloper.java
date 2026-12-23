package me.danialisntcool.gltfapi.client.developer;

import me.danialisntcool.gltfapi.client.platform.FrameEvents;
import me.danialisntcool.gltfapi.client.platform.Platform;
import net.minecraft.client.gui.GuiGraphics;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.logging.LogUtils;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport;
import me.danialisntcool.gltfapi.api.client.GltfValidationReport.Severity;
import me.danialisntcool.gltfapi.client.GltfClientConfig;
import me.danialisntcool.gltfapi.client.gltf.GltfInspection;
import me.danialisntcool.gltfapi.client.gltf.GltfModelManager;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

public final class GltfDeveloper {
    enum Overlay { STATS, BOUNDS, SKELETON, WIREFRAME }

    private static final KeyMapping OPEN = Platform.inGameKey("key.gltf_renderer_api.inspector", "key.categories.gltf_renderer_api");
    private static Session session;

    private GltfDeveloper() {
    }

    public static KeyMapping openKey() {
        return OPEN;
    }

    // While developer mode is off, none of the frame or tick listeners exist.
    public static void applyConfig() {
        boolean wanted = GltfClientConfig.DEVELOPER_MODE.get();
        if (wanted == (session != null)) return;
        if (wanted) {
            while (OPEN.consumeClick()) ;
            session = new Session();
            FrameEvents.register(session);
        } else {
            FrameEvents.unregister(session);
            session.stats.stop();
            session = null;
            GltfInspection.recording(false);
            if (Minecraft.getInstance().screen instanceof InspectorScreen) Minecraft.getInstance().setScreen(null);
        }
    }

    static boolean shows(Overlay overlay) {
        return session != null && session.overlays.contains(overlay);
    }

    static void toggle(Overlay overlay) {
        if (session == null) return;
        if (!session.overlays.remove(overlay)) session.overlays.add(overlay);
        boolean world = session.overlays.stream().anyMatch(shown -> shown != Overlay.STATS);
        if (world != session.world) GltfInspection.recording(world);
        session.world = world;
    }

    static LiveStats.Sample stats() {
        return session == null ? null : session.stats.latest();
    }

    private static final class Session implements FrameEvents.Listener {
        private final Set<Overlay> overlays = EnumSet.noneOf(Overlay.class);
        private final LiveStats stats = new LiveStats();
        private boolean world;

        @Override
        public void tick() {
            while (OPEN.consumeClick()) {
                if (Minecraft.getInstance().screen == null) Minecraft.getInstance().setScreen(new InspectorScreen());
            }
        }

        @Override
        public void beginFrame() {
            if (overlays.contains(Overlay.STATS) || Minecraft.getInstance().screen instanceof InspectorScreen) stats.frame();
            else stats.stop();
        }

        @Override
        public void levelDrawn() {
            if (world) GltfInspection.drawWorld(overlays.contains(Overlay.BOUNDS), overlays.contains(Overlay.SKELETON), overlays.contains(Overlay.WIREFRAME));
        }

        @Override
        public void hudDrawn(GuiGraphics graphics) {
            if (overlays.isEmpty() || Platform.showsDebugScreen() || Minecraft.getInstance().options.hideGui) return;
            StatsPanel.draw(graphics, overlays.contains(Overlay.STATS) ? stats.latest() : null,
                    overlays.contains(Overlay.BOUNDS) || overlays.contains(Overlay.WIREFRAME));
        }
    }

    public static void registerCommands(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("gltf")
                .then(Commands.literal("developer")
                        .then(Commands.literal("on").executes(context -> developer(true)))
                        .then(Commands.literal("off").executes(context -> developer(false))))
                .then(Commands.literal("inspect").executes(context -> inspect()))
                .then(Commands.literal("reload").then(model().executes(GltfDeveloper::reload)))
                .then(Commands.literal("validate")
                        .then(Commands.literal("all").executes(context -> validateAll()))
                        .then(model().executes(GltfDeveloper::validate))));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, ResourceLocation> model() {
        return Commands.argument("model", ResourceLocationArgument.id()).suggests((context, builder) ->
                SharedSuggestionProvider.suggestResource(GltfInspection.entries().stream().map(GltfInspection.Entry::id), builder));
    }

    private static int developer(boolean enabled) {
        GltfClientConfig.DEVELOPER_MODE.set(enabled);
        GltfClientConfig.DEVELOPER_MODE.save();
        applyConfig();
        say(enabled ? Theme.text("command.on", OPEN.getTranslatedKeyMessage()) : Theme.text("command.off"));
        return 1;
    }

    private static int inspect() {
        if (session == null) {
            say(Theme.text("command.enable").withStyle(style -> style.withColor(ChatFormatting.YELLOW)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/gltf developer on"))));
            return 0;
        }
        // The chat screen closes after this command and would close the inspector with it.
        Minecraft.getInstance().tell(() -> Minecraft.getInstance().setScreen(new InspectorScreen()));
        return 1;
    }

    private static int reload(CommandContext<CommandSourceStack> context) {
        ResourceLocation id = context.getArgument("model", ResourceLocation.class);
        GltfModelManager.getInstance().reloadModel(id).thenAcceptAsync(result ->
                say(Component.literal(id + ": " + result.message()).withStyle(result.successful() ? ChatFormatting.GREEN : ChatFormatting.RED)),
                Minecraft.getInstance());
        return 1;
    }

    private static int validate(CommandContext<CommandSourceStack> context) {
        ResourceLocation id = context.getArgument("model", ResourceLocation.class);
        GltfModelManager.getInstance().validate(id).thenAcceptAsync(report -> {
            say(summary(report));
            report.issues().stream().filter(issue -> issue.severity() != Severity.INFO).limit(8).forEach(issue ->
                    say(Component.literal((issue.path().isEmpty() ? "" : issue.path() + ": ") + issue.message())
                            .withStyle(issue.severity() == Severity.ERROR ? ChatFormatting.RED : ChatFormatting.YELLOW)));
        }, Minecraft.getInstance());
        return 1;
    }

    private static Component summary(GltfValidationReport report) {
        return Theme.text("command.summary", report.model().toString(), Theme.text(report.loads() ? "check.loads" : "check.broken"),
                report.count(Severity.ERROR), report.count(Severity.WARNING), report.count(Severity.INFO));
    }

    private static int validateAll() {
        List<CompletableFuture<GltfValidationReport>> reports = new ArrayList<>();
        for (var entry : GltfInspection.entries()) reports.add(GltfModelManager.getInstance().validate(entry.id()));
        say(Theme.text("command.validating", reports.size()));
        Path file = Minecraft.getInstance().gameDirectory.toPath().resolve("logs/gltf-validation.txt").toAbsolutePath().normalize();
        CompletableFuture.allOf(reports.toArray(CompletableFuture<?>[]::new)).thenRunAsync(() -> {
            StringBuilder text = new StringBuilder();
            for (var report : reports) text.append(report.join().text()).append('\n').append("-".repeat(60)).append('\n');
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, text);
            } catch (IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }, net.minecraft.Util.ioPool()).whenCompleteAsync((ignored, failure) -> {
            if (failure != null) {
                LogUtils.getLogger().error("Could not write the glTF validation report", failure);
                say(Theme.text("command.unwritten").withStyle(ChatFormatting.RED));
                return;
            }
            long broken = reports.stream().filter(report -> !report.join().loads()).count();
            say(Theme.text("command.validated", reports.size(), broken).append(" ").append(Component.literal(file.getFileName().toString())
                    .withStyle(style -> style.withUnderlined(true).withClickEvent(new ClickEvent(ClickEvent.Action.OPEN_FILE, file.toString())))));
        }, Minecraft.getInstance());
        return reports.size();
    }

    private static void say(Component message) {
        var player = Minecraft.getInstance().player;
        if (player != null) player.displayClientMessage(message, false);
    }
}