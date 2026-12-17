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
import org.joml.Matrix4f;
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
    public enum Kind { DISC, TOOL, BLOCK, SMALL, BOOK }

    /** A book object is this much of the size of a book in a shelf (those are 4 by 6 by 6 sixteenths of a block, which is big in the hand). */
    public static final float BOOK_SCALE = 0.65f;

    public static final ObjectShape DISC = new ObjectShape(Kind.DISC, HandsOn.DISC_SIZE, HandsOn.DISC_SIZE * 15 / 32.0,
        HandsOn.DISC_SIZE * 10 / 32.0, HandsOn.DISC_SIZE * 0.04, 1f / 32f);
    /** A tool or weapon: a flat plate about half a block across. */
    public static final ObjectShape TOOL = flat(Kind.TOOL, 0.5f);
    /** Anything else that is flat: a small plate. */
    public static final ObjectShape SMALL = flat(Kind.SMALL, 0.24f);
    /** A block: a cube 0.3 across (block models are drawn at half size by the game, hence twice the scale). */
    public static final ObjectShape BLOCK = new ObjectShape(Kind.BLOCK, 0.6f, 0.14, 0.14, 0.14, 0f);

    /** A book as the chiseled bookshelf has it: 4 across, 6 high and 6 deep sixteenths of a block, drawn as a box. */
    public static final ObjectShape BOOK = new ObjectShape(Kind.BOOK, BOOK_SCALE, 0.125 * BOOK_SCALE, 0.1875 * BOOK_SCALE, 0.1875 * BOOK_SCALE, 0f);

    /** The six books of a chiseled bookshelf: the short ones are 5 sixteenths high (types 0 and 4), the rest 6. */
    public static ObjectShape book(int type) {
        int height = type == 0 || type == 4 ? 5 : 6;
        return new ObjectShape(Kind.BOOK, BOOK_SCALE, 0.125 * BOOK_SCALE, height / 32.0 * BOOK_SCALE, 0.1875 * BOOK_SCALE, 0f);
    }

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
        if (stack.is(net.minecraft.tags.ItemTags.BOOKSHELF_BOOKS)) return BOOK;
        if (stack.has(DataComponents.JUKEBOX_PLAYABLE)) return DISC;
        if (stack.getItem() instanceof BlockItem) return BLOCK;
        if (stack.has(DataComponents.TOOL) || stack.getItem() instanceof ProjectileWeaponItem) return TOOL;
        return SMALL;
    }

    /** The same sort of thing at another scale (what Visor draws it at in the hand). */
    public ObjectShape scaled(float newSize) {
        if (newSize <= 0 || size <= 0) return this;
        double k = newSize / size;
        return new ObjectShape(kind, newSize, halfWidth * k, halfHeight * k, halfThick * k, (float) (shift * k));
    }

    /** The physics body for it. */
    public DiscBody makeBody() {
        return new DiscBody(halfWidth, halfHeight, halfThick, kind != Kind.DISC);
    }

    /**
     * How it sits in the hand. Tools sit exactly as the game and Visor already draw a handheld tool in a VR hand, so a
     * tool looks the same in your hand and as an object. Other things are held by the edge, out in front.
     */
    public HeldGrip grip() {
        if (kind != Kind.TOOL) {
            return new HeldGrip(new Vector3f(0, 0, -rim()), new Quaternionf().rotationY((float) (Math.PI / 2)));
        }
        // The way the game turns a handheld item. The object is drawn through the "fixed" display, which already turns
        // it half way round, so that is taken off again.
        Quaternionf turn = vanillaHandheld().getNormalizedRotation(new Quaternionf()).rotateY((float) Math.PI).normalize();
        // The hand goes on the handle: a little in from the sprite's lower corner, which the fixed display has
        // swung to the other side.
        Vector3f handle = new Vector3f(size * 0.28f, -size * 0.28f, 0f);
        return new HeldGrip(turn.transform(handle).negate(), turn);
    }

    /**
     * Where Visor puts a handheld item, from the controller: its chain of turns from the controller to the item's
     * place in the hand (the same one {@code HeldDiscPose} undoes), then the model's own display setting for a handheld
     * item, which is the same for both hands.
     */
    static Matrix4f vanillaHandheld() {
        Matrix4f m = new Matrix4f();
        m.scale(0.9375f);
        m.rotateX((float) Math.toRadians(-90)).rotateY((float) Math.PI);
        m.translate(0f, 0.65f, 0f).translate(0f, -0.65f, 0f);
        m.rotateX((float) Math.toRadians(-90)).rotateY((float) Math.PI);
        m.translate(0f, 0.125f, 0.625f);
        // item/handheld: rotation 0, -90, 55; translation 0, 4, 0.5 (sixteenths); scale 0.85
        m.translate(0f, 4f / 16f, 0.5f / 16f);
        m.rotate(new Quaternionf().rotationXYZ(0f, (float) Math.toRadians(-90), (float) Math.toRadians(55)));
        m.scale(0.85f);
        return m;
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
