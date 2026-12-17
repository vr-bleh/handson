package dev.lumaria.handson;

import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.ObjectShape;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HorizontalDirectionalBlock;
import net.minecraft.world.level.block.LecternBlock;
import net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity;
import net.minecraft.world.level.block.entity.DecoratedPotBlockEntity;
import net.minecraft.world.level.block.entity.LecternBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.decoration.ItemFrame;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Places that take an object: a thing in the world says "put it here" and "take it from here", and a hand does both by
 * touching. Item frames are the first (any object goes in, any comes out); the jukebox keeps its own slot for now.
 */
public final class Sockets {
    private Sockets() {}

    /** How near a frame an object has to be let go to go in, and how far in front of its face it may be. */
    private static final double NEAR = 0.3, AHEAD = 0.35;

    /** Let go of an object next to an empty frame and it goes in. True if it did (the object is then gone). */
    public static boolean intoFrame(ServerPlayer player, PlacedItem object) {
        ItemStack stack = object.getItem();
        if (stack.isEmpty() || stack.getCount() != 1 || object.isRemoved()) return false;
        Vec3 at = object.position();
        ItemFrame best = null;
        double bestDistance = Double.MAX_VALUE;
        for (ItemFrame frame : object.level().getEntitiesOfClass(ItemFrame.class, new AABB(at, at).inflate(NEAR + 0.3),
                candidate -> candidate.getItem().isEmpty() && !candidate.isRemoved())) {
            Vec3 off = at.subtract(frame.position());
            var facing = frame.getDirection();
            double ahead = off.x * facing.getStepX() + off.y * facing.getStepY() + off.z * facing.getStepZ();
            Vec3 along = off.subtract(facing.getStepX() * ahead, facing.getStepY() * ahead, facing.getStepZ() * ahead);
            if (ahead < -0.15 || ahead > AHEAD || along.length() > NEAR) continue;
            if (off.length() < bestDistance) {
                best = frame;
                bestDistance = off.length();
            }
        }
        if (best == null) return false;
        best.setItem(stack.copy());
        best.playSound(SoundEvents.ITEM_FRAME_ADD_ITEM, 1f, 1f);
        object.discard();
        return true;
    }

    /** A slot of a chiseled bookshelf: which shelf and which of its six places. */
    public record ShelfSlot(BlockPos pos, int slot) {}

    /**
     * The slot of a chiseled bookshelf that a point is just in front of, if any. The slots are the same as the game's: two
     * rows of three on the front, each a section of the width. Works the same on both sides.
     */
    public static ShelfSlot shelfSlotAt(Level level, Vec3 at) {
        BlockPos base = BlockPos.containing(at);
        ShelfSlot best = null;
        double bestAhead = Double.MAX_VALUE;
        for (BlockPos pos : BlockPos.betweenClosed(base.offset(-1, -1, -1), base.offset(1, 1, 1))) {
            BlockState state = level.getBlockState(pos);
            if (!state.is(Blocks.CHISELED_BOOKSHELF)) continue;
            var facing = state.getValue(HorizontalDirectionalBlock.FACING);
            double px = at.x - pos.getX(), py = at.y - pos.getY(), pz = at.z - pos.getZ();
            double ahead = (px - 0.5) * facing.getStepX() + (pz - 0.5) * facing.getStepZ() - 0.5;
            if (ahead < -0.4 || ahead > 0.3) continue;
            double x = switch (facing) {
                case NORTH -> 1 - px;
                case SOUTH -> px;
                case WEST -> pz;
                case EAST -> 1 - pz;
                default -> -1;
            };
            if (x < 0 || x > 1 || py < 0 || py > 1) continue;
            int slot = (py >= 0.5 ? 0 : 3) + (x < 0.375 ? 0 : x < 0.6875 ? 1 : 2);
            if (Math.abs(ahead) < bestAhead) {
                bestAhead = Math.abs(ahead);
                best = new ShelfSlot(pos.immutable(), slot);
            }
        }
        return best;
    }

    /**
     * How far into a chiseled bookshelf's recesses a point is (in blocks, 0 at the front), if it is in one; else -1. The
     * recesses are six sixteenths deep and between the posts, as the shelf model has them.
     */
    public static double depthInShelf(Level level, Vec3 at) {
        BlockPos pos = BlockPos.containing(at);
        BlockState state = level.getBlockState(pos);
        if (!state.is(Blocks.CHISELED_BOOKSHELF)) return -1;
        var facing = state.getValue(HorizontalDirectionalBlock.FACING);
        double px = at.x - pos.getX(), py = at.y - pos.getY(), pz = at.z - pos.getZ();
        double depth = -((px - 0.5) * facing.getStepX() + (pz - 0.5) * facing.getStepZ() - 0.5);
        double across = switch (facing) {
            case NORTH, SOUTH -> px;
            default -> pz;
        };
        return depth > 0 && depth < 0.375 && across > 1 / 16.0 && across < 15 / 16.0 && py > 0 && py < 1 ? depth : -1;
    }

    /** The chiseled bookshelf whose recess this point is in, or null. */
    public static BlockPos shelfAround(Level level, Vec3 at) {
        return depthInShelf(level, at) >= 0 ? BlockPos.containing(at) : null;
    }

    /** How many book objects are resting in the recesses of the shelf at this place. */
    public static int restingBooks(Level level, BlockPos pos) {
        int count = 0;
        for (PlacedItem object : level.getEntitiesOfClass(PlacedItem.class, new AABB(pos).deflate(0.01),
                other -> !other.isRemoved() && other.isAsleep() && !other.isHeld() && !other.isFixture())) {
            if (object.shape().kind() == ObjectShape.Kind.BOOK && pos.equals(shelfAround(level, object.position()))) count++;
        }
        return count;
    }

    /** Let go of a book in front of a free slot of a chiseled bookshelf and it goes in. True if it did. */
    public static boolean intoShelf(ServerPlayer player, PlacedItem object) {
        ItemStack stack = object.getItem();
        if (stack.isEmpty() || stack.getCount() != 1 || object.isRemoved() || !stack.is(ItemTags.BOOKSHELF_BOOKS)) return false;
        // Let go well inside a recess, it is not a slot: it stays there as an object and rests on the board.
        if (depthInShelf(object.level(), object.position()) > 0.12) return false;
        ShelfSlot where = shelfSlotAt(object.level(), object.position());
        if (where == null || !(object.level().getBlockEntity(where.pos()) instanceof ChiseledBookShelfBlockEntity shelf)
            || !shelf.getItem(where.slot()).isEmpty()) {
            return false;
        }
        shelf.setItem(where.slot(), stack.copy());
        object.level().playSound(null, where.pos(), stack.is(Items.ENCHANTED_BOOK)
            ? SoundEvents.CHISELED_BOOKSHELF_INSERT_ENCHANTED : SoundEvents.CHISELED_BOOKSHELF_INSERT,
            net.minecraft.sounds.SoundSource.BLOCKS, 1f, 1f);
        object.discard();
        return true;
    }

    /** A free hand at a book in a chiseled bookshelf takes it out as an object. True if it did. */
    public static boolean outOfShelf(ServerPlayer player, InteractionHand hand, HeldGrip grip, float size, boolean visorGrip) {
        if (!player.getItemInHand(hand).isEmpty() || dev.lumaria.handson.api.PhysicsEntity.inHand(player, hand) != null) return false;
        Vec3 at = Hands.position(player, hand);
        ShelfSlot where = shelfSlotAt(player.level(), at);
        if (where == null || !(player.level().getBlockEntity(where.pos()) instanceof ChiseledBookShelfBlockEntity shelf)) return false;
        ItemStack inside = shelf.getItem(where.slot());
        if (inside.isEmpty() || !HandsOn.canBeObject(inside)) return false;
        ItemStack taken = shelf.removeItem(where.slot(), 1);
        if (taken.isEmpty()) return false;
        player.level().playSound(null, where.pos(), taken.is(Items.ENCHANTED_BOOK)
            ? SoundEvents.CHISELED_BOOKSHELF_PICKUP_ENCHANTED : SoundEvents.CHISELED_BOOKSHELF_PICKUP,
            net.minecraft.sounds.SoundSource.BLOCKS, 1f, 1f);
        HeldGrip held = HeldGrip.byTheRim(ObjectShape.of(taken));
        var facing = player.level().getBlockState(where.pos()).getValue(HorizontalDirectionalBlock.FACING);
        // The book is still in its slot and slides out along it as the hand pulls; clear of the shelf it is just held.
        HandsOn.place(player, taken, at, placed -> {
            if (size > 0) placed.setVisorSize(size);
            placed.setAtVisorGrip(false);
            placed.hold(player, hand, held);
            placed.beginPull(where.pos(), where.slot(), facing, bookCentre(where.pos(), where.slot(), facing),
                Hands.tracked(player, hand));
        });
        return true;
    }

    /** Where the middle of a book in a slot is: in the slot, a little behind the front, as the 3D shelf models have them. */
    public static Vec3 bookCentre(BlockPos pos, int slot, net.minecraft.core.Direction facing) {
        // Seen from the front, left to right; the slot's row is the top (0 to 2) or the bottom (3 to 5).
        double across = new double[] {0.1875, 0.5, 0.8125}[slot % 3];
        // Each book stands on the board of its row: the top row on y = 9, the bottom row on y = 1 (sixteenths), and the
        // books are 2.5 or 3 high at the size of a book object, so their middles are half that above the board.
        double[] height = {2.5, 3, 3, 3, 2.5, 3};
        double up = ((slot < 3 ? 9 : 1) + height[slot] / 2) / 16.0;
        double in = 0.1875;
        return switch (facing) {
            case NORTH -> new Vec3(pos.getX() + 1 - across, pos.getY() + up, pos.getZ() + in);
            case SOUTH -> new Vec3(pos.getX() + across, pos.getY() + up, pos.getZ() + 1 - in);
            case WEST -> new Vec3(pos.getX() + in, pos.getY() + up, pos.getZ() + across);
            default -> new Vec3(pos.getX() + 1 - in, pos.getY() + up, pos.getZ() + 1 - across);
        };
    }

    /**
     * A lectern or a decorated pot that a point is just above (their tops are open to the hand), or null. A lectern
     * takes a book on its top; a pot takes anything, one at a time.
     */
    public static BlockPos topSocketAt(Level level, Vec3 at) {
        BlockPos base = BlockPos.containing(at);
        for (BlockPos pos : new BlockPos[] {base, base.below()}) {
            BlockState state = level.getBlockState(pos);
            if (!state.is(Blocks.LECTERN) && !state.is(Blocks.DECORATED_POT)) continue;
            double above = at.y - (pos.getY() + 1);
            if (above < -0.15 || above > 0.35) continue;
            if (Math.abs(at.x - pos.getX() - 0.5) > 0.45 || Math.abs(at.z - pos.getZ() - 0.5) > 0.45) continue;
            return pos.immutable();
        }
        return null;
    }

    /** Let go of something above a lectern (a book) or a decorated pot and it goes in. True if it did. */
    public static boolean intoTop(ServerPlayer player, PlacedItem object) {
        ItemStack stack = object.getItem();
        if (stack.isEmpty() || stack.getCount() != 1 || object.isRemoved()) return false;
        Level level = object.level();
        BlockPos pos = topSocketAt(level, object.position());
        if (pos == null) return false;
        BlockState state = level.getBlockState(pos);
        if (state.is(Blocks.LECTERN)) {
            if (!stack.is(ItemTags.LECTERN_BOOKS) || !LecternBlock.tryPlaceBook(player, level, pos, state, stack.copy())) return false;
        } else if (level.getBlockEntity(pos) instanceof DecoratedPotBlockEntity pot) {
            ItemStack inside = pot.getTheItem();
            boolean room = inside.isEmpty() || ItemStack.isSameItemSameComponents(inside, stack)
                && inside.getCount() < inside.getMaxStackSize();
            if (!room) {
                level.playSound(null, pos, SoundEvents.DECORATED_POT_INSERT_FAIL, net.minecraft.sounds.SoundSource.BLOCKS, 1f, 1f);
                return false;
            }
            ItemStack now = stack.copy();
            if (!inside.isEmpty()) {
                now = inside.copy();
                now.grow(1);
            }
            pot.setTheItem(now);
            pot.wobble(DecoratedPotBlockEntity.WobbleStyle.POSITIVE);
            level.playSound(null, pos, SoundEvents.DECORATED_POT_INSERT, net.minecraft.sounds.SoundSource.BLOCKS, 1f,
                0.7f + 0.5f * now.getCount() / now.getMaxStackSize());
        } else {
            return false;
        }
        object.discard();
        return true;
    }

    /** A free hand over a lectern's book or into a decorated pot takes one out as an object. True if it did. */
    public static boolean outOfTop(ServerPlayer player, InteractionHand hand, HeldGrip grip, float size, boolean visorGrip) {
        if (!player.getItemInHand(hand).isEmpty() || dev.lumaria.handson.api.PhysicsEntity.inHand(player, hand) != null) return false;
        Vec3 at = Hands.position(player, hand);
        Level level = player.level();
        BlockPos pos = topSocketAt(level, at);
        if (pos == null) return false;
        BlockState state = level.getBlockState(pos);
        ItemStack taken = ItemStack.EMPTY;
        if (state.is(Blocks.LECTERN) && level.getBlockEntity(pos) instanceof LecternBlockEntity lectern && lectern.hasBook()) {
            taken = lectern.getBook().copy();
            if (!HandsOn.canBeObject(taken)) return false;
            lectern.setBook(ItemStack.EMPTY);
            LecternBlock.resetBookState(player, level, pos, state, false);
            level.playSound(null, pos, SoundEvents.BOOK_PAGE_TURN, net.minecraft.sounds.SoundSource.BLOCKS, 1f, 1f);
        } else if (level.getBlockEntity(pos) instanceof DecoratedPotBlockEntity pot && !pot.getTheItem().isEmpty()) {
            if (!HandsOn.canBeObject(pot.getTheItem())) return false;
            taken = pot.splitTheItem(1);
            pot.wobble(DecoratedPotBlockEntity.WobbleStyle.POSITIVE);
        }
        if (taken.isEmpty()) return false;
        taken.setCount(1);
        HeldGrip held = grip != null ? grip : HeldGrip.byTheRim(ObjectShape.of(taken));
        HandsOn.place(player, taken, at, placed -> {
            if (size > 0) placed.setVisorSize(size);
            placed.setAtVisorGrip(visorGrip);
            placed.hold(player, hand, held);
        });
        return true;
    }

    /** A free hand takes what is in a frame as an object. True if it did. */
    public static boolean outOfFrame(ServerPlayer player, InteractionHand hand, ItemFrame frame, HeldGrip grip, float size,
                                     boolean visorGrip) {
        ItemStack stack = frame.getItem();
        if (stack.isEmpty() || !HandsOn.canBeObject(stack) || !player.getItemInHand(hand).isEmpty()
            || dev.lumaria.handson.api.PhysicsEntity.inHand(player, hand) != null
            || frame.distanceToSqr(player.getEyePosition()) > 36) {
            return false;
        }
        HeldGrip taken = grip != null ? grip : HeldGrip.byTheRim(ObjectShape.of(stack));
        ItemStack lifted = stack.copy();
        lifted.setCount(1);
        frame.setItem(ItemStack.EMPTY);
        frame.playSound(SoundEvents.ITEM_FRAME_REMOVE_ITEM, 1f, 1f);
        HandsOn.place(player, lifted, Hands.position(player, hand), placed -> {
            if (size > 0) placed.setVisorSize(size);
            placed.setAtVisorGrip(visorGrip);
            placed.hold(player, hand, taken);
        });
        return true;
    }
}
