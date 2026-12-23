package me.danialisntcool.gltfapi.client.gltf;

import me.danialisntcool.gltfapi.generated.ModMetadata;
import net.minecraft.resources.ResourceLocation;

import java.io.IOException;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HexFormat;

final class GltfContainer {
    private static final int GLB_MAGIC = 0x46546C67;
    private static final int JSON_CHUNK = 0x4E4F534A;
    private static final int BIN_CHUNK = 0x004E4942;

    private GltfContainer() {
    }

    static ResourceLocation resolveRelative(String uri, ResourceLocation location) {
        try {
            URI parsed = URI.create(uri);
            if (parsed.isAbsolute() || parsed.getAuthority() != null || parsed.getQuery() != null || parsed.getFragment() != null) {
                throw GltfJsonReader.error("External URI must be a relative resource-pack path: " + uri, location);
            }
            String decoded = parsed.getPath();
            if (decoded.isEmpty() || decoded.startsWith("/") || decoded.startsWith("\\")) {
                throw GltfJsonReader.error("External URI must name a relative resource-pack path", location);
            }
            int separator = location.getPath().lastIndexOf('/');
            String base = separator < 0 ? "" : location.getPath().substring(0, separator + 1);
            Deque<String> parts = new ArrayDeque<>();
            for (String part : (base + decoded).replace('\\', '/').split("/")) {
                if (part.isEmpty() || ".".equals(part)) {
                    continue;
                }
                if ("..".equals(part)) {
                    if (parts.isEmpty()) {
                        throw GltfJsonReader.error("Relative URI escapes its resource namespace: " + uri, location);
                    }
                    parts.removeLast();
                } else {
                    parts.addLast(part);
                }
            }
            return ResourceLocation.fromNamespaceAndPath(location.getNamespace(), String.join("/", parts));
        } catch (IllegalArgumentException | net.minecraft.ResourceLocationException exception) {
            throw new GltfLoadException("Invalid relative URI " + uri + " in " + location, exception);
        }
    }

    static byte[] decodeDataUri(String uri, ResourceLocation location) {
        int comma = uri.indexOf(',');
        if (comma < 0) {
            throw GltfJsonReader.error("Malformed data URI", location);
        }
        String metadata = uri.substring(5, comma);
        String data = uri.substring(comma + 1);
        try {
            boolean base64 = metadata.endsWith(";base64");
            if (base64 && data.indexOf('%') < 0) {
                return Base64.getDecoder().decode(data);
            }
            byte[] encoded = data.getBytes(StandardCharsets.UTF_8);
            int length = 0;
            for (int index = 0; index < encoded.length; index++) {
                byte value = encoded[index];
                if (value == '%') {
                    if (index + 2 >= encoded.length) {
                        throw new IllegalArgumentException("Truncated percent escape");
                    }
                    int hi = HexFormat.fromHexDigit(encoded[++index]);
                    int lo = HexFormat.fromHexDigit(encoded[++index]);
                    value = (byte) ((hi << 4) | lo);
                }
                encoded[length++] = value;
            }
            byte[] decoded = java.util.Arrays.copyOf(encoded, length);
            return base64 ? Base64.getDecoder().decode(decoded) : decoded;
        } catch (IllegalArgumentException exception) {
            throw new GltfLoadException("Malformed data URI in " + location, exception);
        }
    }

    static byte[] readLimited(java.io.InputStream input, String resourceName) throws IOException {
        byte[] bytes = input.readNBytes(ModMetadata.MAX_RESOURCE_BYTES + 1);
        if (bytes.length > ModMetadata.MAX_RESOURCE_BYTES) {
            throw new GltfLoadException("glTF resource exceeds the "
                    + (ModMetadata.MAX_RESOURCE_BYTES / 1024 / 1024) + " MiB limit: " + resourceName);
        }
        return bytes;
    }

    static ParsedContainer parseContainer(byte[] bytes, ResourceLocation location) {
        if (bytes.length >= 4 && ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(0) == GLB_MAGIC) {
            if (bytes.length < 12) {
                throw GltfJsonReader.error("GLB header is truncated", location);
            }
            ByteBuffer data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
            int magic = data.getInt();
            int version = data.getInt();
            long declaredLength = Integer.toUnsignedLong(data.getInt());
            if (magic != GLB_MAGIC || version != 2 || declaredLength != bytes.length) {
                throw GltfJsonReader.error("Invalid GLB 2.0 header", location);
            }
            String json = null;
            byte[] binary = null;
            int chunkIndex = 0;
            while (data.remaining() >= 8) {
                long chunkLengthLong = Integer.toUnsignedLong(data.getInt());
                int chunkType = data.getInt();
                if (chunkLengthLong > data.remaining() || chunkLengthLong > Integer.MAX_VALUE) {
                    throw GltfJsonReader.error("GLB chunk is out of range", location);
                }
                int chunkLength = (int) chunkLengthLong;
                if (chunkLength % 4 != 0) {
                    throw GltfJsonReader.error("GLB chunk length is not aligned to four bytes", location);
                }
                if (chunkType == JSON_CHUNK) {
                    if (chunkIndex != 0) throw GltfJsonReader.error("GLB JSON chunk must come first", location);
                    json = new String(bytes, data.position(), chunkLength, StandardCharsets.UTF_8);
                } else if (chunkType == BIN_CHUNK) {
                    if (chunkIndex != 1 || json == null) throw GltfJsonReader.error("GLB BIN chunk must follow JSON", location);
                    binary = java.util.Arrays.copyOfRange(bytes, data.position(), data.position() + chunkLength);
                } else if (chunkIndex == 0) {
                    throw GltfJsonReader.error("GLB JSON chunk must come first", location);
                }
                data.position(data.position() + chunkLength);
                chunkIndex++;
            }
            if (json == null || data.hasRemaining()) {
                throw GltfJsonReader.error("GLB has no valid JSON chunk", location);
            }
            return new ParsedContainer(json, binary);
        }
        return new ParsedContainer(new String(bytes, StandardCharsets.UTF_8), null);
    }

    record ParsedContainer(String json, byte[] binaryChunk) {
    }
}
