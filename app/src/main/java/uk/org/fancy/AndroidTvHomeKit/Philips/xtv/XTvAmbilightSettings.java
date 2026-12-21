package uk.org.fancy.AndroidTvHomeKit.Philips.xtv;

import android.os.SystemClock;

import java.util.concurrent.CompletableFuture;
import javax.json.Json;
import javax.json.JsonArray;
import javax.json.JsonNumber;
import javax.json.JsonObject;
import javax.json.JsonReader;
import javax.json.JsonValue;

public final class XTvAmbilightSettings {
    private static final String PATH = "menuitems/settings/";

    private final XTvHttp http;
    private CompletableFuture<JsonObject> structure;
    private CompletableFuture<BrightnessSetting> setting;
    private CompletableFuture<StyleSetting> style;
    private volatile int lastActiveStyle;
    private CompletableFuture<Integer> brightness;
    private long brightnessReadAt;

    public XTvAmbilightSettings(XTvHttp http) {
        this.http = http;
    }

    private synchronized CompletableFuture<JsonObject> structure() {
        if (structure == null || structure.isCompletedExceptionally()) {
            structure = http.get(PATH + "structure").thenApply(response -> {
                try (JsonReader reader = Json.createReader(response.getResponseBodyAsStream())) {
                    return reader.readObject();
                }
            });
        }
        return structure;
    }

    private synchronized CompletableFuture<BrightnessSetting> brightnessSetting() {
        if (setting == null || setting.isCompletedExceptionally()) {
            setting = structure().thenApply(tree -> {
                JsonObject node = findContext(tree, "ambilight_brightness");
                if (node == null) return null;
                JsonObject slider = node.getJsonObject("data").getJsonObject("slider_data");
                return new BrightnessSetting(node.getInt("node_id"), slider.getInt("min"),
                    slider.getInt("max"), slider.getInt("step_size", 1));
            });
        }
        return setting;
    }

    private synchronized CompletableFuture<StyleSetting> styleSetting() {
        if (style == null || style.isCompletedExceptionally()) {
            style = structure().thenApply(tree -> {
                JsonObject parent = findContext(tree, "ambilight_style");
                if (parent == null) return null;
                JsonObject off = findContext(parent, "ambilight_off");
                JsonObject video = findContext(parent, "ambilight_follow_video");
                if (off == null || video == null) return null;
                return new StyleSetting(parent.getInt("node_id"), off.getInt("node_id"), video.getInt("node_id"));
            });
        }
        return style;
    }

    private static JsonObject findContext(JsonValue node, String context) {
        if (node instanceof JsonObject) {
            JsonObject item = (JsonObject) node;
            if (context.equals(item.getString("context", ""))) return item;
            for (JsonValue child : item.values()) {
                JsonObject match = findContext(child, context);
                if (match != null) return match;
            }
        } else if (node instanceof JsonArray) {
            for (JsonValue child : (JsonArray) node) {
                JsonObject match = findContext(child, context);
                if (match != null) return match;
            }
        }
        return null;
    }

    private CompletableFuture<JsonObject> readSetting(int id) {
        return http.post(PATH + "current", Json.createObjectBuilder()
            .add("nodes", Json.createArrayBuilder().add(Json.createObjectBuilder().add("nodeid", id)))
            .build()).thenApply(response -> {
                JsonObject result;
                try (JsonReader reader = Json.createReader(response.getResponseBodyAsStream())) {
                    result = reader.readObject();
                }
                JsonArray values = result.getJsonArray("values");
                if (values == null) return null;
                for (JsonValue item : values) {
                    JsonObject entry = (JsonObject) item;
                    JsonObject value = entry.getJsonObject("value");
                    if (value == null || value.getInt("Nodeid", -1) != id) continue;
                    JsonObject data = value.getJsonObject("data");
                    return data != null ? data : entry.getJsonObject("data");
                }
                return null;
            });
    }

    private CompletableFuture<?> writeSetting(int id, String field, int value) {
        JsonObject update = Json.createObjectBuilder()
            .add("values", Json.createArrayBuilder().add(Json.createObjectBuilder()
                .add("value", Json.createObjectBuilder()
                    .add("Nodeid", id)
                    .add("data", Json.createObjectBuilder().add(field, value)))))
            .build();
        return http.post(PATH + "update", update);
    }

    private CompletableFuture<Integer> readActiveStyle(StyleSetting setting) {
        return readSetting(setting.id).thenApply(data -> {
            if (data == null) return null;
            int active = data.getInt("activenode_id", 0);
            if (active == 0) return null;
            if (active != setting.off) lastActiveStyle = active;
            return active;
        });
    }

    public CompletableFuture<Boolean> getPower() {
        return styleSetting().thenCompose(found -> {
            if (found == null) return CompletableFuture.completedFuture(null);
            return readActiveStyle(found).thenApply(active -> active == null ? null : active != found.off);
        });
    }

    public CompletableFuture<Boolean> setPower(boolean on) {
        return styleSetting().thenCompose(found -> {
            if (found == null) return CompletableFuture.completedFuture(false);
            return readActiveStyle(found).thenCompose(active -> {
                if (active == null) return CompletableFuture.completedFuture(false);
                if (on == (active != found.off)) return CompletableFuture.completedFuture(true);
                int target = on ? (lastActiveStyle != 0 ? lastActiveStyle : found.video) : found.off;
                return writeSetting(found.id, "activenode_id", target).thenApply(response -> true);
            });
        });
    }

    public synchronized CompletableFuture<Integer> getBrightness() {
        long now = SystemClock.elapsedRealtime();
        if (brightness != null && now - brightnessReadAt < 1000) return brightness;

        brightnessReadAt = now;
        brightness = brightnessSetting().thenCompose(found -> {
            if (found == null) return CompletableFuture.completedFuture(null);
            return readSetting(found.id).thenApply(data -> {
                JsonNumber current = data == null ? null : data.getJsonNumber("value");
                return current == null ? null : found.toPercent(current.intValue());
            });
        });
        return brightness;
    }

    public CompletableFuture<Boolean> setBrightness(int percent) {
        return brightnessSetting().thenCompose(found -> {
            if (found == null) return CompletableFuture.completedFuture(false);
            int value = found.fromPercent(percent);
            return writeSetting(found.id, "value", value).thenApply(response -> {
                synchronized (this) {
                    brightness = CompletableFuture.completedFuture(found.toPercent(value));
                    brightnessReadAt = SystemClock.elapsedRealtime();
                }
                return true;
            });
        });
    }

    private static class StyleSetting {
        final int id;
        final int off;
        final int video;

        StyleSetting(int id, int off, int video) {
            this.id = id;
            this.off = off;
            this.video = video;
        }
    }

    private static class BrightnessSetting {
        final int id;
        final int min;
        final int max;
        final int step;

        BrightnessSetting(int id, int min, int max, int step) {
            if (max <= min || step < 1) throw new IllegalArgumentException("Invalid Ambilight brightness range");
            this.id = id;
            this.min = min;
            this.max = max;
            this.step = step;
        }

        int toPercent(int value) {
            return Math.max(0, Math.min(100, Math.round((value - min) * 100f / (max - min))));
        }

        int fromPercent(int percent) {
            int value = min + Math.round((max - min) * percent / (100f * step)) * step;
            return Math.max(min, Math.min(max, value));
        }
    }
}
