package dev.lumaria.handson;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.neoforged.fml.loading.FMLPaths;

/** The server's settings, in {@code config/handson.properties}. */
public final class HandsConfig {
    /** The highest Speed or Strength anyone may set for themselves, 1 to 10. Lower it on a server with strangers. */
    public static volatile int maxStat = Stats.MAX;
    /** The hands stay on the end slots of the hotbar (right on the last, left on the first). */
    public static volatile boolean fixedHandSlots = true;
    /** Register Hands On's own controller actions (the inventory button). Turn off if controls misbehave. */
    public static volatile boolean ownActions = true;
    /** How long an object lying in the world lasts before it despawns, in ticks (a dropped item is 6000, five minutes); 0 = never. */
    public static volatile int despawnTicks = 6000;
    /** How many objects one player may keep as decoration (and frozen) at a time; 0 = no limit. */
    public static volatile int maxDecoPerPlayer = 0;
    /** Apply the Hands On controller layout once, by itself. */
    public static volatile boolean autoLayout = true;
    /** The version of the controller layout that has been applied (so it is not forced again). Delete the line to apply it again. */
    public static volatile int layoutVersion = 0;
    /** The layout this version of the mod applies. */
    public static final int LAYOUT = 8;

    private HandsConfig() {}

    static void load() {
        Path file = FMLPaths.CONFIGDIR.get().resolve("handson.properties");
        Properties properties = new Properties();
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                properties.load(in);
            } catch (IOException | IllegalArgumentException e) {
                // Unreadable: the defaults are used, and the file is left for the owner to fix.
            }
        }
        maxStat = Math.max(Stats.MIN, Math.min(Stats.MAX, parse(properties.getProperty("maxStat"), Stats.MAX)));
        properties.setProperty("maxStat", Integer.toString(maxStat));
        // Off by default: log how long the mod's own work takes, every 30 seconds.
        Profile.enabled = Profile.enabled || Boolean.parseBoolean(properties.getProperty("profile", "false").trim());
        properties.setProperty("profile", Boolean.toString(Profile.enabled));
        fixedHandSlots = Boolean.parseBoolean(properties.getProperty("fixedHandSlots", "true").trim());
        autoLayout = Boolean.parseBoolean(properties.getProperty("autoLayout", "true").trim());
        layoutVersion = parse(properties.getProperty("layoutVersion"), 0);
        ownActions = Boolean.parseBoolean(properties.getProperty("ownActions", "true").trim());
        despawnTicks = Math.max(0, parse(properties.getProperty("despawnSeconds"), 300) * 20);
        maxDecoPerPlayer = Math.max(0, parse(properties.getProperty("maxDecoPerPlayer"), 0));
        properties.setProperty("maxDecoPerPlayer", Integer.toString(maxDecoPerPlayer));
        properties.setProperty("despawnSeconds", Integer.toString(despawnTicks / 20));
        properties.setProperty("ownActions", Boolean.toString(ownActions));
        properties.setProperty("fixedHandSlots", Boolean.toString(fixedHandSlots));
        properties.setProperty("autoLayout", Boolean.toString(autoLayout));
        properties.setProperty("layoutVersion", Integer.toString(layoutVersion));
        write(file, properties);
    }

    /** Remember that the controller layout has been applied. */
    public static void markLayoutApplied() {
        layoutVersion = LAYOUT;
        Path file = FMLPaths.CONFIGDIR.get().resolve("handson.properties");
        Properties properties = new Properties();
        if (Files.exists(file)) {
            try (InputStream in = Files.newInputStream(file)) {
                properties.load(in);
            } catch (IOException | IllegalArgumentException e) {
                return;
            }
        }
        properties.setProperty("layoutVersion", Integer.toString(LAYOUT));
        write(file, properties);
    }

    private static void write(Path file, Properties properties) {
        try (OutputStream out = Files.newOutputStream(file)) {
            properties.store(out, "Hands On. maxStat: the highest Speed or Strength a player may set, 1 to 10. profile: log how long Hands On takes."
                + " despawnSeconds: how long an object lasts when not marked as decoration (0 = forever). maxDecoPerPlayer: how many decorations one player may keep (0 = no limit). fixedHandSlots: hands stay on the end hotbar slots. autoLayout: apply the controller layout once. layoutVersion: the layout version applied.");
        } catch (IOException e) {
            // A read-only config folder is not worth stopping the game for.
        }
    }

    private static int parse(String text, int fallback) {
        try {
            return text == null ? fallback : Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
