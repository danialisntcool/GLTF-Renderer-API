package me.danialisntcool.gltfapi.client.developer;

import com.google.gson.JsonParser;
import me.danialisntcool.gltfapi.api.client.GltfAnimationClip;
import me.danialisntcool.gltfapi.client.gltf.GltfChannel;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class InspectorToolsTest {
    private static final GltfAnimationClip CLIP = new GltfAnimationClip(2, 0, 0.5F, 1.25F, 2);

    @Test
    void scrubbingPausesAndStaysInsideTheClip() {
        var playback = new Playback();
        playback.select("walk");
        assertTrue(playback.playing);
        playback.scrub(9, CLIP);
        assertFalse(playback.playing);
        assertEquals(2, playback.time());
        playback.scrub(-1, CLIP);
        assertEquals(0, playback.time());
    }

    @Test
    void steppingVisitsEveryKeyframeInBothDirections() {
        var playback = new Playback();
        playback.select("walk");
        playback.scrub(0, CLIP);
        for (float expected : new float[]{0.5F, 1.25F, 2, 2}) {
            playback.step(1, CLIP);
            assertEquals(expected, playback.time());
        }
        for (float expected : new float[]{1.25F, 0.5F, 0, 0}) {
            playback.step(-1, CLIP);
            assertEquals(expected, playback.time());
        }
    }

    @Test
    void playingAgainAtTheEndRestartsAndAnEmptyClipStaysAtZero() {
        var playback = new Playback();
        playback.select("walk");
        playback.scrub(2, CLIP);
        playback.toggle(CLIP);
        assertTrue(playback.playing);
        assertEquals(0, playback.time());
        playback.select(null);
        assertEquals(0, playback.update(null));
        assertFalse(playback.playing);
    }

    @Test
    void everyTextInTheInspectorIsTranslated() throws IOException {
        var stream = InspectorToolsTest.class.getResourceAsStream("/assets/gltf_renderer_api/lang/en_us.json");
        var language = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
        for (GltfChannel channel : GltfChannel.values()) {
            assertTrue(language.has(channel.key()), channel.key());
            if (channel.component() != null) assertTrue(language.has("gltf_renderer_api.inspector.component." + channel.component()));
        }
        for (GltfChannel.Source source : GltfChannel.Source.values()) {
            assertTrue(language.has("gltf_renderer_api.inspector.explain." + source.name().toLowerCase(Locale.ROOT)), source.name());
        }
        Pattern key = Pattern.compile("(?:Theme\\.text\\(|\\? |: )\"([a-z_]+(?:\\.[a-z_]+)*)\"");
        try (var files = Files.list(Path.of(System.getProperty("gltf.test.sources", "../common/src/main"), "java/me/danialisntcool/gltfapi/client/developer"))) {
            for (Path file : files.toList()) {
                for (String line : Files.readAllLines(file)) {
                    if (!line.contains("Theme.text(")) continue;
                    var matcher = key.matcher(line);
                    while (matcher.find()) {
                        String name = matcher.group(1);
                        assertTrue(language.has("gltf_renderer_api.inspector." + name), file.getFileName() + ": " + name);
                    }
                }
            }
        }
    }
}