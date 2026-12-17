package dev.lumaria.handson.client;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.logging.LogUtils;
import java.io.Reader;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import org.slf4j.Logger;

/**
 * How a book object looks, from {@code assets/handson/books.json}: which model (a normal block model, made in Blockbench) and
 * which cell of the picture a kind of book uses, and a colour per enchantment. Read again whenever resources reload, so a
 * resource pack can change every book without touching the mod.
 */
public final class BookStyles implements ResourceManagerReloadListener {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation FILE = ResourceLocation.fromNamespaceAndPath("handson", "books.json");
    private static final ResourceLocation DEFAULT_MODEL = ResourceLocation.fromNamespaceAndPath("handson", "book/book");

    /** One look: the model, which cell of the picture its pixels are moved to (column: the type; row: coloured, grey or overlay), and a colour that multiplies the tinted faces. */
    public record Style(ResourceLocation model, int column, int row, int tint, int overlayColumn, int overlayRow) {
        public boolean hasOverlay() {
            return overlayRow >= 0;
        }
    }

    private static volatile BookStyles current = new BookStyles();

    private int cellWidth = 16, cellHeight = 12;
    private float offsetX, offsetY = 2, offsetZ;
    private ResourceLocation defaultModel = DEFAULT_MODEL;
    private final Map<String, Style> styles = new HashMap<>();
    /** The model of each of the six types of book. */
    private final ResourceLocation[] typeModels = new ResourceLocation[6];
    private final Map<String, Integer> enchantments = new HashMap<>();
    private Style fallback = new Style(DEFAULT_MODEL, 0, 1, 0x9a9aa8, 0, 2);

    public BookStyles() {
        java.util.Arrays.fill(typeModels, DEFAULT_MODEL);
    }

    public static BookStyles get() {
        return current;
    }

    /** The model a book object can be drawn with, as the game stores standalone models. */
    public static ModelResourceLocation modelKey(ResourceLocation model) {
        return ModelResourceLocation.standalone(model);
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

    private void read(JsonObject json) {
        if (json.has("cell_px")) {
            cellWidth = json.getAsJsonArray("cell_px").get(0).getAsInt();
            cellHeight = json.getAsJsonArray("cell_px").get(1).getAsInt();
        }
        if (json.has("draw_offset_px")) {
            var offset = json.getAsJsonArray("draw_offset_px");
            offsetX = offset.get(0).getAsFloat();
            offsetY = offset.get(1).getAsFloat();
            offsetZ = offset.get(2).getAsFloat();
        }
        if (json.has("default_model")) defaultModel = ResourceLocation.parse(json.get("default_model").getAsString());
        if (json.has("types")) {
            var types = json.getAsJsonArray("types");
            for (int i = 0; i < Math.min(6, types.size()); i++) {
                typeModels[i] = ResourceLocation.parse(types.get(i).getAsJsonObject().get("model").getAsString());
            }
        }
        if (json.has("styles")) {
            for (var entry : json.getAsJsonObject("styles").entrySet()) {
                JsonObject style = entry.getValue().getAsJsonObject();
                Style made = new Style(defaultModel, 0, style.has("row") ? style.get("row").getAsInt() : 0,
                    style.has("tint") ? colour(style.get("tint")) : 0xFFFFFF, 0,
                    style.has("overlay_row") ? style.get("overlay_row").getAsInt() : -1);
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

    /** The look of this book, of one of the six types: its kind's row, the type's column and model, and for an enchanted book the colour of its enchantment. */
    public Style styleFor(ItemStack stack, int type) {
        Style kind = kindOf(stack);
        int column = Math.floorMod(type, 6);
        return new Style(typeModels[column], column, kind.row(), kind.tint(), column, kind.overlayRow());
    }

    private Style kindOf(ItemStack stack) {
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
            if (tint != null) return new Style(base.model(), base.column(), base.row(), tint, base.overlayColumn(), base.overlayRow());
        }
        return base;
    }

    /** How far a style's cell is from cell [0,0], in pixels of the picture. */
    public int[] cellShift(Style style) {
        return new int[] {style.column() * cellWidth, style.row() * cellHeight};
    }

    /** The same for its overlay cell. */
    public int[] overlayShift(Style style) {
        return new int[] {style.overlayColumn() * cellWidth, style.overlayRow() * cellHeight};
    }

    /** How far to shift what is drawn, in blocks: sideways, up, towards the spine side. */
    public float[] offset() {
        return new float[] {offsetX / 16f, offsetY / 16f, offsetZ / 16f};
    }
}
