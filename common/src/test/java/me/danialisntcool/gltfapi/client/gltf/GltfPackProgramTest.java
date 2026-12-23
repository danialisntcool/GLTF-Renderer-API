package me.danialisntcool.gltfapi.client.gltf;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

final class GltfPackProgramTest {
    private static final String SOURCE = """
            #version 330 core
            layout (location = 0) in vec3 iris_Position;
            in vec3 iris_Normal; in ivec2 iris_UV2;
            in vec4 mc_Entity;
            uniform vec3 iris_PositionScale;
            void helper() { }
            void main( void ) { gl_Position = vec4(iris_Position, 1.0); }
            """;

    @Test
    void replacesOnlyTheInputsThatDependOnTheCopy() throws IOException {
        String result = GltfPackProgram.rewrite(SOURCE, List.of("iris_Position", "iris_Normal", "iris_UV2", "mc_Entity"));
        assertTrue(result.contains("in vec3 gltf_In_iris_Position; vec3 iris_Position;"));
        assertTrue(result.contains("iris_UV2 = ivec2(gltf_Lighting.xy);"));
        assertTrue(result.contains("in vec4 mc_Entity;") && result.contains("uniform vec3 iris_PositionScale;"));
        assertFalse(result.contains("layout"));
        assertEquals(1, result.split("void main\\(", -1).length - 1);
        assertTrue(result.startsWith("#version 330 core"));
    }

    @Test
    void inputsThatTheProgramIgnoresStayUntouched() throws IOException {
        String result = GltfPackProgram.rewrite(SOURCE, List.of("iris_Position"));
        assertTrue(result.contains("in vec3 iris_Normal;"));
        assertFalse(result.contains("iris_Normal ="));
    }

    @Test
    void refusesProgramsItCannotCopyFaithfully() {
        var inputs = List.of("iris_Position");
        assertThrows(IOException.class, () -> GltfPackProgram.rewrite(SOURCE.replace("330 core", "120"), inputs));
        assertThrows(IOException.class, () -> GltfPackProgram.rewrite(SOURCE.replace("void helper", "int id = gl_InstanceID; void helper"), inputs));
        assertThrows(IOException.class, () -> GltfPackProgram.rewrite(SOURCE.replace("in vec3 iris_Position", "in Block { vec3 other; } iris_Position"), inputs));
        assertThrows(IOException.class, () -> GltfPackProgram.rewrite(SOURCE.replace("void main", "void start"), inputs));
    }
}
