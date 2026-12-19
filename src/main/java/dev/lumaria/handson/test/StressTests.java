package dev.lumaria.handson.test;

import dev.lumaria.handson.Choice;
import dev.lumaria.handson.Grip;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.PlacedItem;
import dev.lumaria.handson.api.PhysicsEntity;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestGenerator;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.TestFunction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Stress and fuzz tests: many runs, each with its own random seed, of things a player could do in any order, checking
 * after every step that nothing was lost or duplicated and that the hands make sense; and piles and throws of many objects,
 * checking that none falls through anything, leaves the box it is in, or stays awake. A failure names its seed and the
 * last steps, so it can be run again exactly. The number of seeds is -Dhandson.stressSeeds (12 by default).
 */
@GameTestHolder(HandsOn.MODID)
@PrefixGameTestTemplate(false)
public class StressTests {
    private static final int SEEDS = Integer.getInteger("handson.stressSeeds", 12);
    private static final long SEED_BASE = Long.getLong("handson.stressSeedBase", 0);
    private static final String STRUCTURE = HandsOn.MODID + ":empty";

    private static final Item[] OBJECTS = {Items.MUSIC_DISC_CAT, Items.MUSIC_DISC_13, Items.STICK, Items.IRON_SWORD,
        Items.IRON_PICKAXE, Items.STONE, Items.OAK_LOG, Items.BOOK, Items.APPLE, Items.BOW, Items.WHITE_WOOL, Items.MACE};

    private static TestFunction test(String batch, String name, int ticks, Consumer<GameTestHelper> body) {
        return new TestFunction(batch, name, STRUCTURE, ticks, 0, true, body);
    }

    // ---- a closed box: floor, walls and a roof, so whatever is in it has to stay in it ----------------------------------

    /** Inside is x and z from 1 to 4 (three blocks), y from 2 to 5. */
    private static void box(GameTestHelper helper) {
        for (int x = 0; x <= 4; x++) {
            for (int z = 0; z <= 4; z++) {
                helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
                helper.setBlock(new BlockPos(x, 5, z), Blocks.GLASS);
                boolean edge = x == 0 || x == 4 || z == 0 || z == 4;
                for (int y = 2; y <= 4; y++) helper.setBlock(new BlockPos(x, y, z), edge ? Blocks.GLASS : Blocks.AIR);
            }
        }
    }

    private static Vec3 at(GameTestHelper helper, double x, double y, double z) {
        return helper.absoluteVec(new Vec3(x, y, z));
    }

    private static AABB inside(GameTestHelper helper) {
        return new AABB(at(helper, 1, 2, 1), at(helper, 4, 5, 4));
    }

    private static PlacedItem object(GameTestHelper helper, Item item, Vec3 where) {
        PlacedItem placed = HandsOn.PLACED_ITEM.get().create(helper.getLevel());
        placed.setItem(new ItemStack(item));
        placed.moveTo(where.x, where.y, where.z);
        helper.getLevel().addFreshEntity(placed);
        return placed;
    }

    private static Quaternionf randomTurn(Random random) {
        return new Quaternionf().rotationXYZ(random.nextFloat() * 6.28f, random.nextFloat() * 6.28f, random.nextFloat() * 6.28f)
            .normalize();
    }

    private static List<PlacedItem> objectsIn(GameTestHelper helper) {
        return helper.getLevel().getEntitiesOfClass(PlacedItem.class, inside(helper).inflate(0.9), found -> !found.isRemoved());
    }

    /** What is wrong with where the objects are, or null. */
    private static String strays(GameTestHelper helper, List<PlacedItem> objects, boolean mustSleep) {
        AABB room = inside(helper).inflate(0.035);
        StringBuilder wrong = new StringBuilder();
        for (PlacedItem object : objects) {
            if (object.isRemoved()) {
                wrong.append(object.getItem().getItem()).append(" vanished; ");
                continue;
            }
            Vec3 p = object.position();
            if (!Double.isFinite(p.x) || !Double.isFinite(p.y) || !Double.isFinite(p.z)) {
                wrong.append(object.getItem().getItem()).append(" is at NaN; ");
            } else if (!room.contains(p)) {
                Vec3 local = helper.relativeVec(p);
                wrong.append(object.getItem().getItem()).append(String.format(" got out of the box to (%.2f %.2f %.2f); ", local.x, local.y, local.z));
            } else if (mustSleep && !object.isAsleep()) {
                wrong.append(object.getItem().getItem()).append(" is still awake (").append(object.restState()).append("); ");
            }
        }
        return wrong.length() == 0 ? null : wrong.toString();
    }

    /** Diagnostic: how far each kind of object sinks into the floor when it lies still on its own. */
    @GameTestGenerator
    public static Collection<TestFunction> sinking() {
        List<TestFunction> tests = new ArrayList<>();
        tests.add(test("handson_sink", "stress_sinking", 400, helper -> {
            box(helper);
            Random random = new Random(1);
            List<PlacedItem> objects = new ArrayList<>();
            for (int i = 0; i < OBJECTS.length; i++) {
                Item item = OBJECTS[i];
                Vec3 where = at(helper, 1.3 + (i % 4) * 0.75, 3, 1.3 + (i / 4) * 0.9);
                PlacedItem placed = object(helper, item, where);
                placed.setTumble(randomTurn(random), new Vector3f());
                objects.add(placed);
            }
            helper.runAtTickTime(300, () -> {
                StringBuilder out = new StringBuilder();
                double floor = at(helper, 0, 2, 0).y;
                double worst = 0;
                for (PlacedItem o : objects) {
                    double below = floor - o.getY();
                    worst = Math.max(worst, below);
                    out.append(String.format("%s %.3f%s; ", o.getItem().getItem(), o.getY() - floor, o.isAsleep() ? "" : " awake"));
                }
                com.mojang.logging.LogUtils.getLogger().info("Hands On sinking: {}", out);
                helper.assertTrue(worst < 0.005, "centre below the floor by " + worst + ": " + out);
                helper.succeed();
            });
        }));
        return tests;
    }

    // ---- piles: many objects dropped on each other ----------------------------------------------------------------------

    @GameTestGenerator
    public static Collection<TestFunction> piles() {
        List<TestFunction> tests = new ArrayList<>();
        for (int i = 0; i < SEEDS; i++) {
            long seed = SEED_BASE + i;
            tests.add(test("handson_piles", "stress_pile_" + seed, 900, helper -> pile(helper, seed, 30)));
        }
        return tests;
    }

    /** A few big ones: eighty objects in one small box, with the time the physics takes. */
    @GameTestGenerator
    public static Collection<TestFunction> bigPiles() {
        List<TestFunction> tests = new ArrayList<>();
        for (int i = 0; i < Math.max(2, SEEDS / 4); i++) {
            long seed = SEED_BASE + 500 + i;
            tests.add(test("handson_bigpiles", "stress_bigpile_" + seed, 1400, helper -> pile(helper, seed, 80)));
        }
        return tests;
    }

    /** A few long ones: two thousand steps of a player doing anything. */
    @GameTestGenerator
    public static Collection<TestFunction> longHandFuzz() {
        List<TestFunction> tests = new ArrayList<>();
        for (int i = 0; i < Math.max(2, SEEDS / 4); i++) {
            long seed = SEED_BASE + 900 + i;
            tests.add(test("handson_hands_long", "stress_hands_long_" + seed, 6200, helper -> hands(helper, seed, 2000)));
        }
        return tests;
    }

    private static void pile(GameTestHelper helper, long seed, int count) {
        Random random = new Random(seed);
        box(helper);
        List<PlacedItem> objects = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Item item = OBJECTS[random.nextInt(OBJECTS.length)];
            Vec3 where = at(helper, 1.4 + random.nextDouble() * 2.2, 2.3 + random.nextDouble() * 2.4, 1.4 + random.nextDouble() * 2.2);
            int when = i * 3;
            helper.runAtTickTime(1 + when, () -> {
                PlacedItem placed = object(helper, item, where);
                placed.setTumble(randomTurn(random), new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f));
                objects.add(placed);
            });
        }
        int[] awakeAt = new int[3];
        helper.runAtTickTime(count * 3 + 200, () -> awakeAt[0] = awake(objects));
        helper.runAtTickTime(count * 3 + 400, () -> awakeAt[1] = awake(objects));
        helper.runAtTickTime(count * 3 + 600, () -> {
            awakeAt[2] = awake(objects);
            String wrong = strays(helper, objects, true);
            helper.assertTrue(wrong == null, "seed " + seed + ": " + wrong + " (awake after 200/400/600 ticks: "
                + awakeAt[0] + "/" + awakeAt[1] + "/" + awakeAt[2] + ")");
            helper.succeed();
        });
    }

    private static int awake(List<PlacedItem> objects) {
        int n = 0;
        for (PlacedItem object : objects) if (!object.isRemoved() && !object.isAsleep()) n++;
        return n;
    }

    // ---- throws: objects flung hard at the walls, roof and floor, and at each other --------------------------------------

    @GameTestGenerator
    public static Collection<TestFunction> throwsAtWalls() {
        List<TestFunction> tests = new ArrayList<>();
        for (int i = 0; i < SEEDS; i++) {
            long seed = SEED_BASE + i;
            tests.add(test("handson_throws", "stress_throw_" + seed, 700, helper -> throwing(helper, seed, 16)));
        }
        return tests;
    }

    private static void throwing(GameTestHelper helper, long seed, int count) {
        Random random = new Random(seed);
        box(helper);
        List<PlacedItem> objects = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Item item = OBJECTS[random.nextInt(OBJECTS.length)];
            Vec3 where = at(helper, 1.5 + random.nextDouble() * 2, 2.5 + random.nextDouble() * 1.8, 1.5 + random.nextDouble() * 2);
            // Up to a block and a half a tick: as hard as anyone throws.
            Vec3 velocity = new Vec3(random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5).normalize()
                .scale(0.3 + random.nextDouble() * 1.2);
            int when = 1 + i * 6;
            helper.runAtTickTime(when, () -> {
                PlacedItem placed = object(helper, item, where);
                placed.setTumble(randomTurn(random), new Vector3f(random.nextFloat() * 2 - 1, random.nextFloat() * 2 - 1, random.nextFloat() * 2 - 1));
                placed.setDeltaMovement(velocity);
                objects.add(placed);
            });
        }
        for (int t = 10; t < count * 6 + 500; t += 10) {
            helper.runAtTickTime(t, () -> {
                String wrong = strays(helper, objects, false);
                helper.assertTrue(wrong == null, "seed " + seed + " at tick " + helper.getTick() + ": " + wrong);
            });
        }
        helper.runAtTickTime(count * 6 + 500, () -> {
            String wrong = strays(helper, objects, true);
            helper.assertTrue(wrong == null, "seed " + seed + " at the end: " + wrong);
            helper.succeed();
        });
    }

    // ---- hands: a player doing anything, in any order -------------------------------------------------------------------

    @GameTestGenerator
    public static Collection<TestFunction> handFuzz() {
        List<TestFunction> tests = new ArrayList<>();
        for (int i = 0; i < SEEDS; i++) {
            long seed = SEED_BASE + i;
            tests.add(test("handson_hands", "stress_hands_" + seed, 1400, helper -> hands(helper, seed, 300)));
        }
        return tests;
    }

    private static final int STEP_TICKS = 3;

    private static void hands(GameTestHelper helper, long seed, int steps) {
        Random random = new Random(seed);
        box(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        Vec3 stand = at(helper, 2.5, 2, 2.5);
        player.moveTo(stand.x, stand.y, stand.z, 0f, 60f);
        PhysicsEntity.MIRROR_TEST_PLAYERS.add(player.getUUID());
        var inventory = player.getInventory();
        inventory.setItem(1, new ItemStack(Items.MUSIC_DISC_CAT));
        inventory.setItem(2, new ItemStack(Items.IRON_SWORD));
        inventory.setItem(3, new ItemStack(Items.STONE, 5));
        inventory.setItem(4, new ItemStack(Items.BOOK, 2));
        inventory.setItem(5, new ItemStack(Items.APPLE, 3));
        inventory.setItem(9, new ItemStack(Items.MACE));
        inventory.setItem(12, new ItemStack(Items.OAK_LOG, 4));
        for (int i = 0; i < 4; i++) {
            Item item = OBJECTS[random.nextInt(OBJECTS.length)];
            object(helper, item, at(helper, 1.6 + random.nextDouble() * 1.8, 2.4, 1.6 + random.nextDouble() * 1.8));
        }
        Map<Item, Integer> expected = new HashMap<>();
        Map<Item, Integer> used = new HashMap<>();
        Deque<String> history = new ArrayDeque<>();
        helper.runAtTickTime(2, () -> expected.putAll(count(helper, player)));

        for (int step = 0; step < steps; step++) {
            int n = step;
            helper.runAtTickTime(4 + step * STEP_TICKS, () -> {
                String did = act(helper, player, random, used);
                history.addLast(n + ": " + did);
                if (history.size() > 10) history.removeFirst();
                check(helper, player, expected, used, seed, history);
            });
        }
        int end = 4 + steps * STEP_TICKS;
        // Let go of everything, and give it time to land and be counted again.
        helper.runAtTickTime(end, () -> {
            new Grip(false, Grip.LET_GO).apply(player);
            new Grip(true, Grip.LET_GO).apply(player);
            history.addLast("let go of both");
            check(helper, player, expected, used, seed, history);
        });
        helper.runAtTickTime(end + 60, () -> {
            check(helper, player, expected, used, seed, history);
            PhysicsEntity.MIRROR_TEST_PLAYERS.remove(player.getUUID());
            helper.succeed();
        });
    }

    private static InteractionHand handOf(boolean offhand) {
        return offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }

    /** One random thing a player could do. Returns what it was. */
    private static String act(GameTestHelper helper, ServerPlayer player, Random random, Map<Item, Integer> used) {
        boolean offhand = random.nextBoolean();
        InteractionHand hand = handOf(offhand);
        String side = offhand ? "left" : "right";
        List<PlacedItem> objects = objectsIn(helper);
        PlacedItem any = objects.isEmpty() ? null : objects.get(random.nextInt(objects.size()));
        var inventory = player.getInventory();
        int what = random.nextInt(14);
        switch (what) {
            case 0, 1, 2 -> {
                if (any == null) return "grab: nothing there";
                // Within reach of the hand, as a grab would be (a far one is pulled in instead).
                if (random.nextInt(3) > 0 && !any.isHeld()) {
                    Vec3 h = dev.lumaria.handson.Hands.position(player, hand);
                    any.setPos(h.x + random.nextGaussian() * 0.1, h.y + random.nextGaussian() * 0.1, h.z + random.nextGaussian() * 0.1);
                }
                new Grip(offhand, any.getId()).apply(player);
                return side + " grabs " + any.getItem().getItem() + (any.isHeld() ? "" : " (not taken)");
            }
            case 3, 4 -> {
                Vector3f v = new Vector3f((float) random.nextGaussian(), (float) random.nextGaussian(), (float) random.nextGaussian()).mul(0.3f);
                new Grip(offhand, Grip.LET_GO, v, new Vector3f()).apply(player);
                return side + " lets go";
            }
            case 5 -> {
                // What a client's swap click does: an inventory slot into the hand slot, then take it out.
                int slot = random.nextInt(36);
                int handSlot = offhand ? 40 : inventory.selected;
                ItemStack moving = inventory.getItem(slot);
                inventory.setItem(slot, inventory.getItem(handSlot));
                inventory.setItem(handSlot, moving);
                new Grip(offhand, Grip.TAKE_OUT).apply(player);
                return side + " takes out slot " + slot + " (" + moving.getItem() + ")";
            }
            case 6 -> {
                new Grip(offhand, Grip.PUT_AWAY).apply(player);
                return side + " puts away";
            }
            case 7, 8 -> {
                int slot = random.nextInt(36);
                new Grip(offhand, Grip.INTO_SLOT - slot).apply(player);
                return side + " into slot " + slot;
            }
            case 9 -> {
                if (any == null) return "pick up: nothing there";
                new Choice(any.getId(), Choice.PICK_UP).apply(player);
                return "picks up " + any.getItem().getItem();
            }
            case 10 -> {
                if (any == null) return "deco: nothing there";
                new Choice(any.getId(), random.nextBoolean() ? Choice.TOGGLE_DECO : Choice.FREEZE).apply(player);
                return "deco/freeze " + any.getItem().getItem();
            }
            case 11 -> {
                inventory.selected = random.nextInt(9);
                return "selects slot " + inventory.selected;
            }
            case 12 -> {
                new Grip(offhand, Grip.PUT_IN_HAND).apply(player);
                return side + " puts the object in the hand as the item";
            }
            default -> {
                // Used up: eaten, placed, broken (the real item in the hand goes).
                ItemStack inHand = player.getItemInHand(hand);
                if (inHand.isEmpty()) return side + " uses nothing";
                Item gone = inHand.getItem();
                inHand.shrink(1);
                used.merge(gone, 1, Integer::sum);
                return side + " uses up one " + gone;
            }
        }
    }

    /** Every item, wherever it is: inventory (and the carried stack), objects that are not just showing an item in a hand, drops. */
    private static Map<Item, Integer> count(GameTestHelper helper, ServerPlayer player) {
        Map<Item, Integer> counts = new HashMap<>();
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize(); i++) add(counts, inventory.getItem(i));
        add(counts, player.containerMenu.getCarried());
        AABB around = inside(helper).inflate(0.9);
        for (PlacedItem object : helper.getLevel().getEntitiesOfClass(PlacedItem.class, around, found -> !found.isRemoved())) {
            if (!object.isMirrored()) add(counts, object.getItem());
        }
        for (ItemEntity drop : helper.getLevel().getEntitiesOfClass(ItemEntity.class, around, found -> !found.isRemoved())) {
            add(counts, drop.getItem());
        }
        return counts;
    }

    private static void add(Map<Item, Integer> counts, ItemStack stack) {
        if (!stack.isEmpty()) counts.merge(stack.getItem(), stack.getCount(), Integer::sum);
    }

    private static void check(GameTestHelper helper, ServerPlayer player, Map<Item, Integer> expected, Map<Item, Integer> used, long seed,
                              Deque<String> history) {
        if (expected.isEmpty()) return;
        Map<Item, Integer> now = count(helper, player);
        if (Boolean.getBoolean("handson.stressVerbose")) {
            StringBuilder hands = new StringBuilder();
            for (InteractionHand hand : InteractionHand.values()) {
                PhysicsEntity held = PhysicsEntity.inHand(player, hand);
                hands.append(hand).append("=").append(player.getItemInHand(hand)).append(held == null ? "" : " holding " + held + (held.isMirrored() ? " (mirrored)" : "")).append(" ");
            }
            StringBuilder objects = new StringBuilder();
            for (PlacedItem o : helper.getLevel().getEntitiesOfClass(PlacedItem.class, inside(helper).inflate(30), f -> true)) {
                Vec3 l = helper.relativeVec(o.position());
                objects.append(String.format("%d:%s%s(%.2f %.2f %.2f) ", o.getId(), o.getItem(), o.isRemoved() ? "[removed]" : "", l.x, l.y, l.z));
            }
            com.mojang.logging.LogUtils.getLogger().info("stress seed {} after [{}]: {} | {} | {}", seed, history.peekLast(), now, hands, objects);
        }
        StringBuilder wrong = new StringBuilder();
        java.util.Set<Item> all = new java.util.HashSet<>(expected.keySet());
        all.addAll(now.keySet());
        for (Item item : all) {
            int want = expected.getOrDefault(item, 0) - used.getOrDefault(item, 0);
            int have = now.getOrDefault(item, 0);
            if (have != want) wrong.append(item).append(" ").append(have).append(" (should be ").append(want).append("); ");
        }
        // Each hand holds one thing at most, and a held object is not empty.
        for (InteractionHand hand : InteractionHand.values()) {
            int held = 0;
            for (PlacedItem object : objectsIn(helper)) {
                if (object.isHeldBy(player, hand)) {
                    held++;
                    if (object.getItem().isEmpty()) wrong.append("an empty object is held; ");
                }
            }
            if (held > 1) wrong.append(hand).append(" holds ").append(held).append(" objects; ");
        }
        // Nothing got out of the box (it would be lost to the count, and is a bug of its own).
        List<PlacedItem> loose = new ArrayList<>();
        for (PlacedItem object : helper.getLevel().getEntitiesOfClass(PlacedItem.class, inside(helper).inflate(3), f -> !f.isRemoved() && !f.isHeld())) {
            loose.add(object);
        }
        String strayed = strays(helper, loose, false);
        if (strayed != null) wrong.append(strayed);
        for (PlacedItem object : objectsIn(helper)) {
            if (object.getItem().isEmpty()) wrong.append("an empty object is in the world; ");
        }
        if (wrong.length() > 0) {
            PhysicsEntity.MIRROR_TEST_PLAYERS.remove(player.getUUID());
            helper.fail("seed " + seed + ": " + wrong + " after: " + String.join(" | ", history));
        }
    }
}
