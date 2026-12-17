package dev.lumaria.handson.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.slf4j.Logger;

/**
 * How a book object is drawn, from {@code assets/handson/books.json} and the picture it names, so the look of every book
 * (colours per kind of book, a colour per enchantment, where it sits, how big it is drawn) can be changed by a resource
 * pack without touching the mod. Read again whenever resources reload.
 */
public final class BookStyles implements ResourceManagerReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation FILE = ResourceLocation.fromNamespaceAndPath("handson", "books.json");

    /** One look: which cell of the picture, and a colour that multiplies it (white for none). */
    public record Style(int column, int row, int tint) {}

    /** The face boxes, in pixels, as {x, y, width, height} inside a cell. */
    public static final String[] FACE_NAMES = {"front", "back", "left", "right", "top", "bottom"};

    private static volatile BookStyles current = new BookStyles();

    public BookStyles() {
        defaults();
    }

    private ResourceLocation texture = ResourceLocation.fromNamespaceAndPath("handson", "textures/book/books.png");
    private int sheetWidth = 64, sheetHeight = 48, cellWidth = 16, cellHeight = 12;
    private float boxWidth = 4, boxHeight = 6, boxDepth = 6;
    private float offsetX, offsetY = 2, offsetZ;
    private final Map<String, int[]> faces = new HashMap<>();
    private final Map<String, Style> styles = new HashMap<>();
    private final Map<String, Integer> enchantments = new HashMap<>();
    private Style fallback = new Style(1, 1, 0xFFFFFF);

    public static BookStyles get() {
        return current;
    }

    @Override
    public void onResourceManagerReload(ResourceManager manager) {
        BookStyles loaded = new BookStyles();
        var found = manager.getResource(FILE);
        if (found.isPresent()) {
            try (Reader reader = found.get().openAsReader()) {
                loaded.read(JsonParser.parseReader(reader).getAsJsonObject());
            } catch (Exception e) {
                LOGGER.warn("Hands On: could not read books.json, using the built-in look: {}", e.toString());
            }
        }
        current = loaded;
    }

    private void defaults() {
        faces.put("front", new int[] {0, 0, 4, 6});
        faces.put("back", new int[] {4, 0, 4, 6});
        faces.put("left", new int[] {8, 0, 6, 6});
        faces.put("right", new int[] {0, 6, 6, 6});
        faces.put("top", new int[] {6, 6, 4, 6});
        faces.put("bottom", new int[] {10, 6, 4, 6});
    }

    private void read(JsonObject json) {
        if (json.has("texture")) texture = ResourceLocation.parse(json.get("texture").getAsString());
        if (json.has("texture_size")) {
            sheetWidth = json.getAsJsonArray("texture_size").get(0).getAsInt();
            sheetHeight = json.getAsJsonArray("texture_size").get(1).getAsInt();
        }
        if (json.has("cell_px")) {
            cellWidth = json.getAsJsonArray("cell_px").get(0).getAsInt();
            cellHeight = json.getAsJsonArray("cell_px").get(1).getAsInt();
        }
        if (json.has("box_px")) {
            var box = json.getAsJsonArray("box_px");
            boxWidth = box.get(0).getAsFloat();
            boxHeight = box.get(1).getAsFloat();
            boxDepth = box.get(2).getAsFloat();
        }
        if (json.has("draw_offset_px")) {
            var offset = json.getAsJsonArray("draw_offset_px");
            offsetX = offset.get(0).getAsFloat();
            offsetY = offset.get(1).getAsFloat();
            offsetZ = offset.get(2).getAsFloat();
        }
        if (json.has("faces")) {
            for (var entry : json.getAsJsonObject("faces").entrySet()) {
                var box = entry.getValue().getAsJsonArray();
                faces.put(entry.getKey(), new int[] {box.get(0).getAsInt(), box.get(1).getAsInt(), box.get(2).getAsInt(),
                    box.get(3).getAsInt()});
            }
        }
        if (json.has("styles")) {
            for (var entry : json.getAsJsonObject("styles").entrySet()) {
                JsonObject style = entry.getValue().getAsJsonObject();
                var cell = style.getAsJsonArray("cell");
                Style made = new Style(cell.get(0).getAsInt(), cell.get(1).getAsInt(),
                    style.has("tint") ? colour(style.get("tint")) : 0xFFFFFF);
                if (entry.getKey().equals("default")) fallback = made;
                else styles.put(entry.getKey(), made);
            }
        }
        if (json.has("enchantments")) {
            for (var entry : json.getAsJsonObject("enchantments").entrySet()) {
                enchantments.put(entry.getKey(), colour(entry.getValue()));
            }
        }
    }

    private static int colour(JsonElement element) {
        String text = element.getAsString().replace("#", "");
        return (int) Long.parseLong(text, 16) & 0xFFFFFF;
    }

    /** The look of this book: its kind's cell, and for an enchanted book the colour of its enchantment. */
    public Style styleFor(ItemStack stack) {
        ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
        Style base = styles.getOrDefault(id.toString(), fallback);
        ItemEnchantments stored = stack.get(DataComponents.STORED_ENCHANTMENTS);
        if (stored != null && !stored.isEmpty()) {
            // The enchantment with the highest level, ties broken by name, so the same book is always the same colour.
            String best = null;
            int bestLevel = -1;
            for (var entry : stored.entrySet()) {
                String name = entry.getKey().unwrapKey().map(key -> key.location().toString()).orElse("");
                int level = entry.getIntValue();
                if (level > bestLevel || level == bestLevel && best != null && name.compareTo(best) < 0) {
                    best = name;
                    bestLevel = level;
                }
            }
            Integer tint = best == null ? null : enchantments.get(best);
            if (tint != null) return new Style(base.column(), base.row(), tint);
        }
        return base;
    }

    public ResourceLocation texture() {
        return texture;
    }

    /** The pixel box of a face as texture coordinates in 0 to 1: u0, v0, u1, v1 for the cell. */
    public float[] uv(String face, Style style) {
        int[] box = faces.getOrDefault(face, faces.get("front"));
        float x = style.column() * cellWidth + box[0], y = style.row() * cellHeight + box[1];
        return new float[] {x / sheetWidth, y / sheetHeight, (x + box[2]) / sheetWidth, (y + box[3]) / sheetHeight};
    }

    /** Half the box, in blocks: across, up, deep. */
    public float[] half() {
        return new float[] {boxWidth / 32f, boxHeight / 32f, boxDepth / 32f};
    }

    /** How far to shift what is drawn, in blocks: sideways, up, towards the spine side. */
    public float[] offset() {
        return new float[] {offsetX / 16f, offsetY / 16f, offsetZ / 16f};
    }
}
