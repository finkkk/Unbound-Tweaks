package io.github.finkkk.unboundtweaks.boss;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import net.minecraft.resources.ResourceLocation;

/**
 * 存档级 Boss 倍率 JSON 文件读写器（{@code unboundtweaks-bosses.json}）。
 * <p>
 * 读取阶段限制文件体积与条目数防止畸形文件拖垮服务端；写入阶段通过同目录临时文件配合原子替换防止半写损坏。
 */
final class BossSettingsFile {
    private static final Gson JSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int SCHEMA_VERSION = 1;
    private static final int MAX_BYTES = 128 * 1024;
    private static final int MAX_ENTRIES = 1024;
    private final Path path;

    BossSettingsFile(Path path) {
        this.path = Objects.requireNonNull(path, "path");
    }

    BossSettings read() throws IOException {
        try (var input = Files.newInputStream(path)) {
            byte[] bytes = input.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new IOException("Boss settings exceed " + MAX_BYTES + " bytes.");
            }
            return parse(new String(bytes, StandardCharsets.UTF_8));
        } catch (NoSuchFileException ignored) {
            return BossSettings.DEFAULT;
        } catch (JsonParseException | IllegalArgumentException exception) {
            throw new IOException("Invalid boss settings: " + exception.getMessage(), exception);
        }
    }

    void write(BossSettings settings) throws IOException {
        Objects.requireNonNull(settings, "settings");
        JsonObject root = new JsonObject();
        root.addProperty("version", SCHEMA_VERSION);
        root.add("global", encode(settings.global()));
        JsonObject bosses = new JsonObject();
        new TreeMap<>(settings.overrides()).forEach((id, values) -> bosses.add(id.toString(), encode(values)));
        root.add("bosses", bosses);

        byte[] bytes = (JSON.toJson(root) + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("Boss settings exceed " + MAX_BYTES + " bytes.");
        }
        Path parent = path.toAbsolutePath().getParent();
        if (parent == null) {
            throw new IOException("Boss settings path has no parent directory: " + path);
        }
        Files.createDirectories(parent);
        Path temp = Files.createTempFile(parent, "unboundtweaks-boss-", ".tmp");
        try {
            Files.write(temp, bytes);
            moveIntoPlace(temp, path);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void moveIntoPlace(Path temp, Path target) throws IOException {
        try {
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException ignored) {
            // 部分文件系统或跨挂载点不支持原子替换时，安全降级为普通覆盖移动。
            Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static BossSettings parse(String text) {
        JsonObject root = object(JsonParser.parseString(text), "settings");
        double version = number(root, "version");
        if (!Double.isFinite(version) || version != SCHEMA_VERSION) {
            throw new IllegalArgumentException("Unsupported settings version.");
        }
        BossSettings.Multipliers global = decode(object(root.get("global"), "global"));
        JsonObject rawBosses = object(root.get("bosses"), "bosses");
        if (rawBosses.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("Too many boss entries (limit " + MAX_ENTRIES + ").");
        }
        Map<ResourceLocation, BossSettings.Multipliers> bosses = new TreeMap<>();
        for (var entry : rawBosses.entrySet()) {
            ResourceLocation id = ResourceLocation.tryParse(entry.getKey());
            if (id == null || !entry.getKey().equals(id.toString()) || !BossCatalog.isUnboundId(id)) {
                throw new IllegalArgumentException("Invalid Unbound boss ID: " + entry.getKey());
            }
            bosses.put(id, decode(object(entry.getValue(), entry.getKey())));
        }
        return new BossSettings(global, bosses);
    }

    private static JsonObject object(JsonElement value, String name) {
        if (value == null || !value.isJsonObject()) {
            throw new IllegalArgumentException(name + " must be an object.");
        }
        return value.getAsJsonObject();
    }

    private static double number(JsonObject source, String field) {
        JsonElement value = source.get(field);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) {
            throw new IllegalArgumentException(field + " must be a number.");
        }
        double parsed = value.getAsDouble();
        if (!Double.isFinite(parsed)) {
            throw new IllegalArgumentException(field + " must be a finite number.");
        }
        return parsed;
    }

    private static BossSettings.Multipliers decode(JsonObject value) {
        return new BossSettings.Multipliers(number(value, "health"), number(value, "damage"));
    }

    private static JsonObject encode(BossSettings.Multipliers value) {
        JsonObject result = new JsonObject();
        result.addProperty("health", value.health());
        result.addProperty("damage", value.damage());
        return result;
    }
}
