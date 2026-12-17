package dev.lumaria.handson.api;

import dev.lumaria.handson.HandsOn;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * How big a physical object is and how it is held, worked out from the item. Four kinds:
 * a music disc (an oval plate), a tool or weapon (a big flat plate), a block (a small cube) and
 * anything else (a small flat plate). Everything is measured in blocks.
 *
 * @param kind        what sort of thing it is, for tests and for the renderer
 * @param size        how much the item's model is scaled down to when drawn
 * @param halfWidth   half across the face, along its width
 * @param halfHeight  half across the face, along its height
 * @param halfThick   half its thickness
 * @param shift       how far the model is drawn off its middle, in model units after scaling
 */
public record ObjectShape(Kind kind, float size, double halfWidth, double halfHeight, double halfThick, float shift) {
    public enum Kind { DISC, TOOL, BLOCK, SMALL }

    public static final ObjectShape DISC = new ObjectShape(Kind.DISC, HandsOn.DISC_SIZE, HandsOn.DISC_SIZE * 15 / 32.0,
        HandsOn.DISC_SIZE * 10 / 32.0, HandsOn.DISC_SIZE * 0.04, 1f / 32f);
    /** A tool or weapon: a flat plate about half a block across. */
    public static final ObjectShape TOOL = flat(Kind.TOOL, 0.5f);
    /** Anything else that is flat: a small plate. */
    public static final ObjectShape SMALL = flat(Kind.SMALL, 0.24f);
    /** A block: a cube 0.3 across (block models are drawn at half size by the game, hence twice the scale). */
    public static final ObjectShape BLOCK = new ObjectShape(Kind.BLOCK, 0.6f, 0.14, 0.14, 0.14, 0f);

    private static ObjectShape flat(Kind kind, float size) {
        return new ObjectShape(kind, size, size * 0.45, size * 0.45, size * 0.04, 0f);
    }

    /** Item tags that decide the shape of items the game cannot tell apart, mod items included. Empty unless filled. */
    public static final TagKey<Item> AS_DISC = tag("shape_disc"), AS_TOOL = tag("shape_tool"),
        AS_BLOCK = tag("shape_block"), AS_SMALL = tag("shape_small");

    private static TagKey<Item> tag(String name) {
        return TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, name));
    }

    public static ObjectShape of(ItemStack stack) {
        if (stack.isEmpty()) return DISC;
        // What a pack says wins over what the game would guess.
        if (stack.is(AS_DISC)) return DISC;
        if (stack.is(AS_TOOL)) return TOOL;
        if (stack.is(AS_BLOCK)) return BLOCK;
        if (stack.is(AS_SMALL)) return SMALL;
        if (stack.has(DataComponents.JUKEBOX_PLAYABLE)) return DISC;
        if (stack.getItem() instanceof BlockItem) return BLOCK;
        if (stack.has(DataComponents.TOOL) || stack.getItem() instanceof ProjectileWeaponItem) return TOOL;
        return SMALL;
    }

    /** The physics body for it. */
    public DiscBody makeBody() {
        return new DiscBody(halfWidth, halfHeight, halfThick);
    }

    /**
     * How it sits in the hand. Tools are held by the handle: their sprite runs from the handle in one corner to the tip
     * in the opposite one, so that diagonal points away from the hand and the flat of the blade faces sideways. Other
     * things are held by the edge, out in front.
     */
    public HeldGrip grip() {
        if (kind != Kind.TOOL) {
            return new HeldGrip(new Vector3f(0, 0, -rim()), new Quaternionf().rotationY((float) (Math.PI / 2)));
        }
        // Handle to tip along the sprite's diagonal becomes handle to tip away from the hand, the blade's flat facing
        // sideways, and the hand is a quarter of the way in from the handle's corner.
        Quaternionf turn = new Quaternionf().rotationY((float) (Math.PI / 2)).rotateZ((float) (-Math.PI / 4));
        Vector3f handle = new Vector3f(-size * 0.28f, -size * 0.28f, 0);
        return new HeldGrip(turn.transform(handle).negate(), turn);
    }

    /** How far in front of the hand its middle is when held by the rim. */
    public float rim() {
        return (float) (Math.max(halfHeight, halfThick) * 1.15);
    }

    /** The box around it, for the game's own idea of where the entity is. Never smaller than before. */
    public double bound() {
        return Math.max(0.4, 2 * Math.max(halfWidth, halfHeight) + 0.1);
    }
}
