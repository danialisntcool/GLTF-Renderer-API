package me.danialisntcool.gltfapi.client.gltf;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;

import java.util.List;

abstract class GltfJsonReader {
    final ResourceLocation location;

    GltfJsonReader(ResourceLocation location) {
        this.location = location;
    }

    JsonArray array(JsonObject object, String name) {
        return object.has(name) ? object.getAsJsonArray(name) : new JsonArray();
    }

    JsonArray requiredArray(JsonObject object, String name) {
        if (!object.has(name) || !object.get(name).isJsonArray()) {
            throw error("Missing required array " + name);
        }
        return object.getAsJsonArray(name);
    }

    JsonObject object(JsonObject object, String name) {
        return object.has(name) ? object.getAsJsonObject(name) : new JsonObject();
    }

    JsonObject requiredObject(JsonObject object, String name) {
        if (!object.has(name) || !object.get(name).isJsonObject()) {
            throw error("Missing required object " + name);
        }
        return object.getAsJsonObject(name);
    }

    int integer(JsonObject object, String name, int fallback) {
        return object.has(name) ? exactInt(object.get(name), name) : fallback;
    }

    int exactInt(JsonElement element, String name) {
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            try {
                return element.getAsBigDecimal().intValueExact();
            } catch (NumberFormatException | ArithmeticException failure) {
                throw error("Integer out of range or fractional: " + name);
            }
        }
        throw error("Expected an integer for " + name);
    }

    int requiredInt(JsonObject object, String name) {
        if (!object.has(name)) {
            throw error("Missing required integer " + name);
        }
        return exactInt(object.get(name), name);
    }

    String string(JsonObject object, String name, String fallback) {
        return object.has(name) ? object.get(name).getAsString() : fallback;
    }

    String requiredString(JsonObject object, String name) {
        if (!object.has(name)) {
            throw error("Missing required string " + name);
        }
        return object.get(name).getAsString();
    }

    boolean booleanValue(JsonObject object, String name, boolean fallback) {
        return object.has(name) ? object.get(name).getAsBoolean() : fallback;
    }

    float[] floatArray(JsonObject object, String name, float[] fallback) {
        if (!object.has(name)) {
            return fallback;
        }
        JsonArray values = object.getAsJsonArray(name);
        float[] result = new float[values.size()];
        for (int index = 0; index < values.size(); index++) {
            result[index] = finite(values.get(index).getAsFloat(), name);
        }
        return result;
    }

    float finite(float value, String field) {
        if (!Float.isFinite(value)) throw error("Non-finite value in " + field);
        return value;
    }

    Quaternionf rotation(float[] values, int offset) {
        checkRotation(values, offset);
        return new Quaternionf(values[offset], values[offset + 1], values[offset + 2], values[offset + 3]).normalize();
    }

    void checkRotation(float[] values, int offset) {
        float lengthSquared = 0;
        for (int i = offset; i < offset + 4; i++) lengthSquared += values[i] * values[i];
        if (!Float.isFinite(lengthSquared) || lengthSquared == 0) throw error("Invalid rotation quaternion");
    }

    float floatValue(JsonObject object, String name, float fallback) {
        return object.has(name) ? finite(object.get(name).getAsFloat(), name) : fallback;
    }

    <T> T indexed(List<T> values, int index, String type) {
        if (index < 0 || index >= values.size()) {
            throw error("Invalid " + type + " index " + index);
        }
        return values.get(index);
    }

    GltfLoadException error(String message) {
        return error(message, location);
    }

    static GltfLoadException error(String message, ResourceLocation location) {
        return new GltfLoadException(message + " in " + location);
    }
}
