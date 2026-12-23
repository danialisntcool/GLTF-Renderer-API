package me.danialisntcool.gltfapi.client.gltf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

final class GltfFixture {
    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final List<String> views = new ArrayList<>();
    private final List<String> accessors = new ArrayList<>();
    private final List<String> primitives = new ArrayList<>();
    private final List<String> meshes = new ArrayList<>();
    private final List<String> materials = new ArrayList<>();
    private final List<String> images = new ArrayList<>();
    private final List<String> nodes = new ArrayList<>();
    private final StringBuilder extra = new StringBuilder();
    private final Set<String> required = new TreeSet<>();

    int accessor(int component, String type, float... values) {
        int width = switch (type) { case "SCALAR" -> 1; case "VEC2" -> 2; case "VEC3" -> 3; case "VEC4" -> 4; default -> 16; };
        ByteBuffer data = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) if (component == 5126) data.putFloat(value); else data.putInt((int) value);
        views.add("{\"buffer\":0,\"byteOffset\":%d,\"byteLength\":%d}".formatted(bytes.size(), data.capacity()));
        bytes.writeBytes(data.array());
        accessors.add("{\"bufferView\":%d,\"componentType\":%d,\"count\":%d,\"type\":\"%s\"}"
                .formatted(views.size() - 1, component, values.length / width, type));
        return accessors.size() - 1;
    }

    int texture(int width, int height, int... rgba) {
        images.add("{\"uri\":\"data:image/png;base64,%s\"}".formatted(Base64.getEncoder().encodeToString(png(width, height, rgba))));
        return images.size() - 1;
    }

    int material(String json) {
        materials.add(json);
        return materials.size() - 1;
    }

    GltfFixture primitive(String attributes, int indices, int material) {
        return primitive(attributes, indices, material, "");
    }

    GltfFixture primitive(String attributes, int indices, int material, String suffix) {
        primitives.add("{\"attributes\":{%s},\"indices\":%d,\"material\":%d%s}".formatted(attributes, indices, material, suffix));
        return this;
    }

    GltfFixture variant(String suffix) {
        String last = primitives.remove(primitives.size() - 1);
        primitives.add(last.substring(0, last.length() - 1) + suffix + "}");
        return this;
    }

    // Ends the current mesh and returns its index.
    int mesh() {
        meshes.add("{\"primitives\":[" + String.join(",", primitives) + "]}");
        primitives.clear();
        return meshes.size() - 1;
    }

    GltfFixture node(String json) {
        nodes.add(json);
        return this;
    }

    GltfFixture extra(String json) {
        extra.append(',').append(json);
        return this;
    }

    GltfFixture require(String... names) {
        required.addAll(List.of(names));
        return this;
    }

    GltfFixture quad(int material) {
        return quad(material, 1, false);
    }

    GltfFixture quad(int material, float size, boolean mirroredUv) {
        float left = mirroredUv ? 1 : 0;
        int position = accessor(5126, "VEC3", -size, -size, 0, size, -size, 0, size, size, 0, -size, size, 0);
        int normal = accessor(5126, "VEC3", 0, 0, 1, 0, 0, 1, 0, 0, 1, 0, 0, 1);
        int uv = accessor(5126, "VEC2", left, 1, 1 - left, 1, 1 - left, 0, left, 0);
        int indices = accessor(5125, "SCALAR", 0, 1, 2, 0, 2, 3);
        return primitive("\"POSITION\":%d,\"NORMAL\":%d,\"TEXCOORD_0\":%d".formatted(position, normal, uv), indices, material);
    }

    GltfFixture box(int material) {
        float[] positions = new float[72], normals = new float[72], uvs = new float[48], indices = new float[36];
        for (int face = 0; face < 6; face++) {
            int axis = face / 2, u = (axis + 1) % 3, v = (axis + 2) % 3;
            float side = face % 2 == 0 ? 1 : -1;
            for (int corner = 0; corner < 4; corner++) {
                int vertex = face * 4 + corner;
                positions[vertex * 3 + axis] = side;
                positions[vertex * 3 + u] = (corner == 1 || corner == 2 ? 1 : -1) * side;
                positions[vertex * 3 + v] = corner > 1 ? 1 : -1;
                normals[vertex * 3 + axis] = side;
                uvs[vertex * 2] = corner == 1 || corner == 2 ? 1 : 0;
                uvs[vertex * 2 + 1] = corner > 1 ? 0 : 1;
            }
            int[] order = {0, 1, 2, 0, 2, 3};
            for (int index = 0; index < 6; index++) indices[face * 6 + index] = face * 4 + order[index];
        }
        return primitive("\"POSITION\":%d,\"NORMAL\":%d,\"TEXCOORD_0\":%d".formatted(accessor(5126, "VEC3", positions),
                accessor(5126, "VEC3", normals), accessor(5126, "VEC2", uvs)), accessor(5125, "SCALAR", indices), material);
    }

    GltfFixture sphere(int material, float radius, int rows) {
        int columns = rows * 2;
        float[] positions = new float[(rows + 1) * (columns + 1) * 3];
        float[] normals = new float[positions.length];
        float[] uvs = new float[positions.length / 3 * 2];
        float[] tangents = new float[positions.length / 3 * 4];
        float[] indices = new float[rows * columns * 6];
        for (int row = 0, vertex = 0; row <= rows; row++) {
            double theta = Math.PI * row / rows;
            for (int column = 0; column <= columns; column++, vertex++) {
                double phi = 2 * Math.PI * column / columns;
                float x = (float) (Math.sin(theta) * Math.sin(phi)), y = (float) Math.cos(theta), z = (float) (Math.sin(theta) * Math.cos(phi));
                float[] n = {x, y, z};
                for (int axis = 0; axis < 3; axis++) {
                    normals[vertex * 3 + axis] = n[axis];
                    positions[vertex * 3 + axis] = n[axis] * radius;
                }
                uvs[vertex * 2] = (float) column / columns;
                uvs[vertex * 2 + 1] = (float) row / rows;
                tangents[vertex * 4] = (float) Math.cos(phi);
                tangents[vertex * 4 + 2] = (float) -Math.sin(phi);
                tangents[vertex * 4 + 3] = 1;
            }
        }
        int output = 0;
        for (int row = 0; row < rows; row++) for (int column = 0; column < columns; column++) {
            int a = row * (columns + 1) + column, b = a + columns + 1;
            for (int index : new int[]{a, b, b + 1, a, b + 1, a + 1}) indices[output++] = index;
        }
        return primitive("\"POSITION\":%d,\"NORMAL\":%d,\"TEXCOORD_0\":%d,\"TANGENT\":%d".formatted(
                accessor(5126, "VEC3", positions), accessor(5126, "VEC3", normals), accessor(5126, "VEC2", uvs),
                accessor(5126, "VEC4", tangents)), accessor(5125, "SCALAR", indices), material);
    }

    String json() {
        if (nodes.isEmpty()) nodes.add("{\"mesh\":0}");
        if (!primitives.isEmpty()) mesh();
        String body = String.join(",", materials);
        Set<String> used = new TreeSet<>(required);
        var matcher = Pattern.compile("(?:KHR|EXT)_[a-z_]+").matcher(body + extra + nodes);
        while (matcher.find()) used.add(matcher.group());
        StringBuilder textures = new StringBuilder();
        for (int index = 0; index < images.size(); index++) textures.append(index == 0 ? "" : ",").append("{\"source\":").append(index).append("}");
        StringBuilder roots = new StringBuilder();
        for (int index = 0; index < nodes.size(); index++) roots.append(index == 0 ? "" : ",").append(index);
        return "{\"asset\":{\"version\":\"2.0\"},\"extensionsUsed\":" + names(used) + ",\"extensionsRequired\":" + names(required)
                + ",\"buffers\":[{\"byteLength\":" + bytes.size() + ",\"uri\":\"data:application/octet-stream;base64,"
                + Base64.getEncoder().encodeToString(bytes.toByteArray()) + "\"}],\"bufferViews\":[" + String.join(",", views)
                + "],\"accessors\":[" + String.join(",", accessors) + "],\"images\":[" + String.join(",", images)
                + "],\"textures\":[" + textures + "],\"materials\":[" + body + "],\"meshes\":["
                + String.join(",", meshes) + "],\"nodes\":[" + String.join(",", nodes) + "]"
                + (extra.indexOf("\"scenes\"") >= 0 ? "" : ",\"scenes\":[{\"nodes\":[" + roots + "]}]") + extra + "}";
    }

    byte[] glb() {
        byte[] json = json().getBytes(StandardCharsets.UTF_8);
        int padded = json.length + 3 & ~3;
        ByteBuffer data = ByteBuffer.allocate(20 + padded).order(ByteOrder.LITTLE_ENDIAN);
        data.putInt(0x46546C67).putInt(2).putInt(20 + padded).putInt(padded).putInt(0x4E4F534A).put(json);
        while (data.hasRemaining()) data.put((byte) ' ');
        return data.array();
    }

    void write(Path pack, String name) throws IOException {
        Path file = pack.resolve("assets/test/models/gltf/" + name);
        Files.createDirectories(file.getParent());
        if (name.endsWith(".glb")) Files.write(file, glb()); else Files.writeString(file, json());
    }

    private static String names(Set<String> values) {
        return values.isEmpty() ? "[]" : "[\"" + String.join("\",\"", values) + "\"]";
    }

    static byte[] png(int width, int height, int... rgba) {
        ByteBuffer rows = ByteBuffer.allocate((width * 4 + 1) * height);
        for (int y = 0; y < height; y++) {
            rows.put((byte) 0);
            for (int x = 0; x < width; x++) rows.putInt(rgba[(y * width + x) % rgba.length]);
        }
        var deflater = new Deflater();
        deflater.setInput(rows.array());
        deflater.finish();
        var compressed = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        while (!deflater.finished()) compressed.write(buffer, 0, deflater.deflate(buffer));
        deflater.end();
        var output = new ByteArrayOutputStream();
        output.writeBytes(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10});
        chunk(output, "IHDR", ByteBuffer.allocate(13).putInt(width).putInt(height).put(new byte[]{8, 6, 0, 0, 0}).array());
        chunk(output, "IDAT", compressed.toByteArray());
        chunk(output, "IEND", new byte[0]);
        return output.toByteArray();
    }

    private static void chunk(ByteArrayOutputStream output, String type, byte[] data) {
        byte[] body = ByteBuffer.allocate(4 + data.length).put(type.getBytes(StandardCharsets.US_ASCII)).put(data).array();
        var crc = new CRC32();
        crc.update(body);
        output.writeBytes(ByteBuffer.allocate(12 + data.length).putInt(data.length).put(body).putInt((int) crc.getValue()).array());
    }
}
