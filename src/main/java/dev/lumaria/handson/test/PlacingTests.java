package dev.lumaria.handson.test;

import dev.lumaria.handson.Flight;
import dev.lumaria.handson.Grip;
import dev.lumaria.handson.Hold;
import dev.lumaria.handson.HandsConfig;
import dev.lumaria.handson.Ships;
import dev.lumaria.handson.Stats;
import dev.lumaria.handson.Surfaces;
import dev.lumaria.handson.Hands;
import dev.lumaria.handson.api.PhysicsEntity;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.PlacedItem;
import java.util.List;
import java.util.function.Consumer;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import java.util.Optional;
import dev.lumaria.handson.api.DiscBody;
import dev.lumaria.handson.api.HandBody;
import dev.lumaria.handson.api.HeldGrip;
import org.joml.Vector3d;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(HandsOn.MODID)
@PrefixGameTestTemplate(false)
public class PlacingTests {
    private static ServerPlayer player(GameTestHelper helper, boolean sneaking) {
        floor(helper);
        ServerPlayer player = helper.makeMockServerPlayerInLevel();
        Vec3 at = helper.absoluteVec(new Vec3(2.5, 2, 2.5));
        player.moveTo(at.x, at.y, at.z, 0f, 80f);
        player.setShiftKeyDown(sneaking);
        return player;
    }

    private static void floor(GameTestHelper helper) {
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) helper.setBlock(new BlockPos(x, 1, z), Blocks.STONE);
    }

    private static PlacedItem spawn(GameTestHelper helper) {
        floor(helper);
        PlacedItem placed = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(2.5, 4, 2.5));
        placed.setItem(new ItemStack(Items.MUSIC_DISC_CAT));
        return placed;
    }

    @GameTest(template = "empty")
    public static void sneakDropPlacesADisc(GameTestHelper helper) {
        ServerPlayer player = player(helper, true);
        player.drop(new ItemStack(Items.MUSIC_DISC_CAT), true);
        helper.succeedWhen(() -> {
            helper.assertEntityPresent(HandsOn.PLACED_ITEM.get());
            helper.assertEntityNotPresent(net.minecraft.world.entity.EntityType.ITEM);
        });
    }

    @GameTest(template = "empty")
    public static void ordinaryDropsAreUnchanged(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        ItemEntity disc = player.drop(new ItemStack(Items.MUSIC_DISC_CAT), true);
        player.setShiftKeyDown(true);
        ItemEntity dirt = player.drop(new ItemStack(Items.PAPER), true);
        helper.assertTrue(disc != null && dirt != null, "a normal drop was taken over");
        helper.assertEntityNotPresent(HandsOn.PLACED_ITEM.get());
        helper.succeed();
    }

    /** How far the middle of a disc lying flat is above the floor. */
    private static final double FLAT = HandsOn.DISC_SIZE * 0.04;

    private static double floorTop(GameTestHelper helper) {
        return helper.absolutePos(new BlockPos(2, 2, 2)).getY();
    }

    private static Vector3f face(PlacedItem placed) {
        return placed.getOrientation().transform(new Vector3f(0, 0, 1));
    }

    private static void assertRestsFlat(GameTestHelper helper, PlacedItem placed, double surface) {
        double height = placed.getY() - surface;
        helper.assertTrue(Math.abs(height - FLAT) < 0.012, "height " + height);
        helper.assertTrue(Math.abs(face(placed).y) > 0.99f, "not flat: " + face(placed).y);
        helper.assertTrue(placed.getDeltaMovement().length() < 0.01, "still moving");
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fallsRestsAndFallsAgain(GameTestHelper helper) {
        PlacedItem placed = spawn(helper);
        placed.layFlat();
        helper.runAtTickTime(60, () -> {
            assertRestsFlat(helper, placed, floorTop(helper));
            helper.setBlock(new BlockPos(2, 1, 2), Blocks.AIR);
        });
        helper.runAtTickTime(90, () -> {
            helper.assertTrue(placed.getY() < floorTop(helper) - 0.5, "did not fall when the block went");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void savesAndGivesBack(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        CompoundTag saved = new CompoundTag();
        placed.saveWithoutId(saved);
        placed.setItem(ItemStack.EMPTY);
        placed.load(saved);
        helper.assertTrue(placed.getItem().is(Items.MUSIC_DISC_CAT), "item lost in saving");
        // Its menu's "pick up" (asked twice: the second finds nothing).
        new dev.lumaria.handson.Choice(placed.getId(), dev.lumaria.handson.Choice.PICK_UP).apply(player);
        new dev.lumaria.handson.Choice(placed.getId(), dev.lumaria.handson.Choice.PICK_UP).apply(player);
        helper.assertTrue(player.getMainHandItem().is(Items.MUSIC_DISC_CAT), "not in hand");
        helper.assertTrue(player.getInventory().countItem(Items.MUSIC_DISC_CAT) == 1, "duplicated");
        helper.assertTrue(placed.isRemoved(), "still in the world");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void farGrabFliesToTheHand(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        new Grip(false, placed.getId()).apply(player);
        helper.assertTrue(!placed.isHeld(), "in the hand at once");
        helper.succeedWhen(() -> helper.assertTrue(
            placed.isHeldBy(player, InteractionHand.MAIN_HAND) && !placed.isRemoved(), "never arrived"));
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void openingTheGripStopsThePull(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        new Grip(false, placed.getId()).apply(player);
        new Grip(false, Grip.LET_GO).apply(player);
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(player.getMainHandItem().isEmpty() && !placed.isRemoved(), "it kept coming");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void thrownItemTravelsAndStops(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        new Grip(false, Grip.LET_GO, new Vector3f(0.15f, 0.25f, 0f),
            new Vector3f()).apply(player);
        helper.assertTrue(player.getMainHandItem().isEmpty(), "still held");
        List<PlacedItem> thrown = helper.getLevel().getEntitiesOfClass(PlacedItem.class, player.getBoundingBox().inflate(4));
        helper.assertTrue(thrown.size() == 1, "nothing was thrown");
        PlacedItem placed = thrown.get(0);
        double startX = placed.getX();
        helper.runAtTickTime(150, () -> {
            helper.assertTrue(placed.getX() - startX > 0.7, "went only " + (placed.getX() - startX));
            assertRestsFlat(helper, placed, floorTop(helper));
            helper.succeed();
        });
    }

    /** A disc set down with a given attitude, its middle at a height above the floor. */
    private static PlacedItem setDown(GameTestHelper helper, double x, double height, Quaternionf attitude) {
        floor(helper);
        PlacedItem placed = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(x, 2 + height, 2.5));
        placed.setItem(new ItemStack(Items.MUSIC_DISC_CAT));
        placed.setTumble(attitude, new Vector3f());
        return placed;
    }

    private static Quaternionf lying() {
        return new Quaternionf().rotationX((float) (-Math.PI / 2));
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void bouncesWhenItLandsFlat(GameTestHelper helper) {
        PlacedItem placed = setDown(helper, 2.5, 1.5, lying());
        boolean[] bounced = {false};
        helper.onEachTick(() -> {
            if (placed.getDeltaMovement().y > 0.02) bounced[0] = true;
        });
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(bounced[0], "did not bounce");
            assertRestsFlat(helper, placed, floorTop(helper));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void standsOnItsRimWhenLetGoUpright(GameTestHelper helper) {
        // Ten degrees off upright, which a hand easily is.
        PlacedItem placed = setDown(helper, 2.5, HandsOn.DISC_SIZE * 10 / 32 + 0.03, new Quaternionf().rotationX((float) Math.toRadians(10)));
        placed.standIfNearlyUpright();
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(Math.abs(face(placed).y) < 0.08f, "fell over: " + face(placed).y);
            helper.assertTrue(placed.getY() - floorTop(helper) > HandsOn.DISC_SIZE * 0.25, "not standing: " + (placed.getY() - floorTop(helper)));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void topplesWhenTiltedTooFar(GameTestHelper helper) {
        PlacedItem placed = setDown(helper, 2.5, 0.2, new Quaternionf().rotationX((float) Math.toRadians(35)));
        placed.standIfNearlyUpright();
        helper.runAtTickTime(60, () -> {
            assertRestsFlat(helper, placed, floorTop(helper));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void doesNotSinkIntoTheFloorOnLanding(GameTestHelper helper) {
        PlacedItem placed = setDown(helper, 2.5, 1.5, new Quaternionf().rotationXYZ(0.7f, 0.3f, 0.9f));
        double[] deepest = {0};
        helper.onEachTick(() -> {
            Quaternionf turned = placed.getOrientation();
            for (int i = 0; i < 32; i++) {
                double angle = Math.PI * 2 * i / 32;
                Vector3f rim = turned.transform(new Vector3f((float) (Math.cos(angle) * HandsOn.DISC_SIZE * 15 / 32),
                    (float) (Math.sin(angle) * HandsOn.DISC_SIZE * 10 / 32), 0));
                deepest[0] = Math.max(deepest[0], floorTop(helper) - (placed.getY() + rim.y));
            }
        });
        helper.runAtTickTime(80, () -> {
            helper.assertTrue(deepest[0] < 0.03, "sank " + deepest[0]);
            assertRestsFlat(helper, placed, floorTop(helper));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void tipsOffAnEdgeWhenItsMiddleIsPastIt(GameTestHelper helper) {
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.STONE);
        // The block ends at x = 3. The middle is just past it, most of the near half is not.
        PlacedItem placed = setDown(helper, 3.04, 1.05, lying());
        double[] mostTilted = {1};
        helper.onEachTick(() -> {
            if (placed.getY() > floorTop(helper) + 0.6) mostTilted[0] = Math.min(mostTilted[0], Math.abs(face(placed).y));
        });
        helper.runAtTickTime(80, () -> {
            helper.assertTrue(mostTilted[0] < 0.9, "did not tilt over the edge: " + mostTilted[0]);
            helper.assertTrue(placed.getY() < floorTop(helper) + 0.3, "still up there");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void staysOnAnEdgeWhenItsMiddleIsNotPastIt(GameTestHelper helper) {
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.STONE);
        PlacedItem placed = setDown(helper, 2.93, 1.05, lying());
        helper.runAtTickTime(60, () -> {
            assertRestsFlat(helper, placed, floorTop(helper) + 1);
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void gripRefusesWhatItShould(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.PAPER));
        new Grip(false, placed.getId()).apply(player);
        new Grip(false, Grip.LET_GO).apply(player);
        helper.assertTrue(!placed.isRemoved(), "grabbed with a full hand");
        helper.assertTrue(player.getMainHandItem().is(Items.PAPER), "let go of an ordinary item");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aSwipedHandKnocksItAway(GameTestHelper helper) {
        PlacedItem placed = setDown(helper, 1.5, 0.05, lying());
        double floor = floorTop(helper);
        double[] start = {0};
        helper.runAtTickTime(20, () -> start[0] = placed.getX());
        // A hand sweeping past in +x, at the height of the disc.
        for (int tick = 0; tick < 5; tick++) {
            double along = -0.35 + tick * 0.15;
            helper.runAtTickTime(21 + tick, () -> placed.touch(new DiscBody.Ball(
                new Vector3d(start[0] + along, floor + 0.03, placed.getZ()), 0.06, new Vector3d(0.15, 0, 0))));
        }
        helper.runAtTickTime(70, () -> {
            helper.assertTrue(placed.getX() - start[0] > 0.3, "barely moved: " + (placed.getX() - start[0]));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void restsOnAHandAndFallsWhenItGoes(GameTestHelper helper) {
        PlacedItem placed = setDown(helper, 2.5, 1.2, lying());
        double floor = floorTop(helper);
        double x = placed.getX(), z = placed.getZ();
        boolean[] held = {true};
        helper.onEachTick(() -> {
            if (held[0]) placed.touch(new DiscBody.Ball(new Vector3d(x, floor + 1.1, z), 0.06, new Vector3d()));
        });
        helper.runAtTickTime(40, () -> {
            helper.assertTrue(placed.getY() > floor + 1.1, "fell through the hand: " + (placed.getY() - floor));
            held[0] = false;
        });
        helper.runAtTickTime(80, () -> {
            helper.assertTrue(placed.getY() < floor + 0.3, "hung in the air");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void keepsTheSpotItWasGrabbedBy(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        placed.setPos(hand.x, hand.y, hand.z);
        Quaternionf turn = new Quaternionf().rotationZ(0.4f);
        new Grip(false, placed.getId(), new Vector3f(), new Vector3f(), Optional.of(new Vec3(0.1, 0.02, -0.05)), turn)
            .apply(player);
        helper.assertTrue(placed.isHeldBy(player, InteractionHand.MAIN_HAND), "not held");
        helper.assertTrue(Math.abs(placed.heldGrip().offset().x - 0.1f) < 0.001, "grip not kept");
        helper.assertTrue(player.getMainHandItem().isEmpty(), "turned into an item");
        Vec3 seen = player.getEyePosition().add(0.4, -0.2, 0);
        new Grip(false, Grip.LET_GO, new Vector3f(), new Vector3f(), Optional.of(seen), turn).apply(player);
        helper.assertTrue(!placed.isRemoved() && !placed.isHeld(), "not the same object let loose");
        helper.assertTrue(placed.position().distanceTo(seen) < 0.001, "not where it was seen");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void appearsAlreadyAtTheRightAngle(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        Quaternionf turn = new Quaternionf().rotationXYZ(0.5f, 0.9f, 0.3f);
        Vec3 seen = player.getEyePosition().add(0.4, -0.2, 0);
        // What the disc is like at the moment it joins, which is what players are sent first.
        Quaternionf[] joined = {null};
        Consumer<EntityJoinLevelEvent> watch = event -> {
            if (event.getEntity() instanceof PlacedItem item && item.position().distanceTo(seen) < 0.01) {
                joined[0] = item.getOrientation();
            }
        };
        NeoForge.EVENT_BUS.addListener(watch);
        new Grip(false, Grip.LET_GO, new Vector3f(), new Vector3f(), Optional.of(seen), turn).apply(player);
        NeoForge.EVENT_BUS.unregister(watch);
        helper.assertTrue(joined[0] != null && Math.abs(joined[0].dot(turn)) > 0.999f, "joined as " + joined[0]);
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void passesFromOneHandToTheOther(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        placed.setPos(hand.x, hand.y, hand.z);
        new Grip(false, placed.getId()).apply(player);
        new Grip(true, placed.getId()).apply(player);
        helper.assertTrue(placed.isHeldBy(player, InteractionHand.OFF_HAND), "not in the second hand");
        helper.assertTrue(!placed.isHeldBy(player, InteractionHand.MAIN_HAND), "still in the first");
        // The first hand opening afterwards drops nothing.
        new Grip(false, Grip.LET_GO).apply(player);
        helper.assertTrue(placed.isHeldBy(player, InteractionHand.OFF_HAND), "dropped by the other hand");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void heldFollowsTheHandAndDropsWithoutOne(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        new Grip(false, Grip.TAKE_OUT).apply(player);
        helper.assertTrue(player.getMainHandItem().isEmpty(), "still an item");
        PhysicsEntity placed = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        helper.assertTrue(placed != null, "nothing held");
        Vec3 before = placed.position();
        player.teleportTo(player.getX() + 1, player.getY(), player.getZ());
        helper.runAtTickTime(5, () -> {
            helper.assertTrue(Math.abs(placed.getX() - before.x - 1) < 0.1, "did not follow: " + (placed.getX() - before.x));
            player.setHealth(0);
        });
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(!placed.isHeld() && !placed.isRemoved(), "still held by the dead");
            helper.assertTrue(Math.abs(placed.getY() - floorTop(helper)) < 0.2, "did not fall");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void canBePutAway(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        new Grip(false, Grip.TAKE_OUT).apply(player);
        PhysicsEntity placed = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        new Grip(false, Grip.PUT_AWAY).apply(player);
        helper.assertTrue(placed != null && placed.isRemoved(), "still out");
        helper.assertTrue(player.getInventory().countItem(Items.MUSIC_DISC_CAT) == 1, "not exactly one in the inventory");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aThrowStartsAlreadyOnItsWay(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        Vec3 seen = player.getEyePosition().add(0.4, -0.2, 0);
        new Grip(false, Grip.LET_GO, new Vector3f(0.4f, 0.1f, 0f), new Vector3f(), Optional.of(seen), new Quaternionf())
            .apply(player);
        List<PlacedItem> out = helper.getLevel().getEntitiesOfClass(PlacedItem.class, player.getBoundingBox().inflate(4),
            item -> !item.isRemoved());
        helper.assertTrue(out.size() == 1 && out.get(0).getX() - seen.x > 0.25,
            "still at the hand: " + (out.isEmpty() ? "gone" : out.get(0).getX() - seen.x));
        helper.succeed();
    }

    private static Vector3d move(GameTestHelper helper, HandBody hand, Vec3 to) {
        Vec3 real = helper.absoluteVec(to);
        Vec3 home = helper.absoluteVec(new Vec3(1.5, 3.0, 2.5));
        return hand.follow(HandBody.blocks(helper.getLevel()), new Vector3d(real.x, real.y, real.z),
            HandBody.arm(new Quaternionf()), 10, new Vector3d(home.x, home.y, home.z));
    }

    @GameTest(template = "empty")
    public static void aHandStopsOnTheFloorAndSlides(GameTestHelper helper) {
        floor(helper);
        double top = floorTop(helper);
        HandBody hand = new HandBody();
        Vector3d free = move(helper, hand, new Vec3(1.5, 2.5, 2.5));
        Vec3 asked = helper.absoluteVec(new Vec3(1.5, 2.5, 2.5));
        helper.assertTrue(free.distance(new Vector3d(asked.x, asked.y, asked.z)) < 0.01,
            "held back in open air");
        // Reach down into the floor and along: it should stay on top and still move along.
        Vector3d down = move(helper, hand, new Vec3(2.4, 1.7, 2.5));
        helper.assertTrue(down.y > top + 0.05, "sank into the floor: " + (down.y - top));
        helper.assertTrue(down.x - free.x > 0.8, "did not slide: " + (down.x - free.x));
        // Lifting it again lets it go straight back to the controller.
        Vector3d up = move(helper, hand, new Vec3(2.4, 2.5, 2.5));
        helper.assertTrue(Math.abs(up.y - top - 0.5) < 0.01, "stuck: " + (up.y - top));
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aHandDoesNotPushThroughAWall(GameTestHelper helper) {
        floor(helper);
        for (int y = 2; y < 5; y++) helper.setBlock(new BlockPos(3, y, 2), Blocks.STONE);
        double face = helper.absolutePos(new BlockPos(3, 2, 2)).getX();
        HandBody hand = new HandBody();
        move(helper, hand, new Vec3(2.6, 2.5, 2.5));
        Vector3d stopped = move(helper, hand, new Vec3(3.4, 2.5, 2.5));
        helper.assertTrue(stopped.x < face - 0.05, "went in: " + (stopped.x - face));
        // Reaching far past never takes it through; it stays on the body's side.
        for (int i = 0; i < 20; i++) {
            Vector3d far = move(helper, hand, new Vec3(3.9, 2.5, 2.5));
            helper.assertTrue(far.x < face - 0.04, "went through: " + (far.x - face));
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aDiscRestsOnAnotherAndFallsWhenItGoes(GameTestHelper helper) {
        PlacedItem lower = setDown(helper, 2.5, 0.05, lying());
        double floor = floorTop(helper);
        PlacedItem[] upper = {null};
        helper.runAtTickTime(10, () -> {
            upper[0] = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(2.5, 2.3, 2.5));
            upper[0].setItem(new ItemStack(Items.MUSIC_DISC_CAT));
            upper[0].setTumble(lying(), new Vector3f());
        });
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(upper[0].getY() - lower.getY() > 0.012, "went through: " + (upper[0].getY() - lower.getY()));
            lower.discard();
        });
        helper.runAtTickTime(95, () -> {
            helper.assertTrue(upper[0].getY() - floor < 0.02, "hung in the air: " + (upper[0].getY() - floor));
            helper.succeed();
        });
    }


    /** What the lag was: objects that never fall asleep keep the physics running every tick for good. */
    @GameTest(template = "empty", timeoutTicks = 500)
    public static void aPileOfObjectsAllFallAsleep(GameTestHelper helper) {
        floor(helper);
        net.minecraft.world.item.Item[] things = {Items.MUSIC_DISC_CAT, Items.STICK, Items.IRON_SWORD, Items.STONE, Items.BOOK,
            Items.MUSIC_DISC_CAT, Items.IRON_PICKAXE, Items.STONE, Items.MUSIC_DISC_13, Items.STICK};
        PlacedItem[] pile = new PlacedItem[things.length];
        for (int i = 0; i < things.length; i++) {
            final int n = i;
            helper.runAtTickTime(i * 4, () -> {
                pile[n] = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(2.5 + (n % 3) * 0.1, 3 + n * 0.15, 2.5 + (n % 2) * 0.1));
                pile[n].setItem(new ItemStack(things[n]));
            });
        }
        helper.runAtTickTime(400, () -> {
            StringBuilder awake = new StringBuilder();
            for (int i = 0; i < pile.length; i++) {
                if (!pile[i].isAsleep()) awake.append(things[i]).append(' ');
            }
            helper.assertTrue(awake.length() == 0, "still awake after 400 ticks: " + awake);
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aMovingDiscKnocksAnother(GameTestHelper helper) {
        PlacedItem still = setDown(helper, 2.5, 0.03, lying());
        double[] start = {0};
        helper.runAtTickTime(20, () -> {
            start[0] = still.getX();
            PlacedItem sliding = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(1.8, 2.03, 2.5));
            sliding.setItem(new ItemStack(Items.MUSIC_DISC_CAT));
            sliding.setTumble(lying(), new Vector3f());
            sliding.setDeltaMovement(0.35, 0.02, 0);
        });
        helper.runAtTickTime(70, () -> {
            helper.assertTrue(still.getX() - start[0] > 0.05, "was not moved: " + (still.getX() - start[0]));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aDiscRestsOnAnArm(GameTestHelper helper) {
        PlacedItem placed = setDown(helper, 2.5, 1.0, lying());
        double floor = floorTop(helper);
        Vector3d a = new Vector3d(placed.getX() - 0.3, floor + 0.8, placed.getZ());
        Vector3d b = new Vector3d(placed.getX() + 0.3, floor + 0.8, placed.getZ());
        helper.onEachTick(() -> placed.touch(new DiscBody.Ball(a, b, 0.06, new Vector3d())));
        helper.runAtTickTime(50, () -> {
            helper.assertTrue(placed.getY() > floor + 0.82, "fell through the arm: " + (placed.getY() - floor));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void discsShareTheirMomentum(GameTestHelper helper) {
        PlacedItem still = setDown(helper, 2.6, 0.03, lying());
        double[] x = {0, 0};
        PlacedItem[] sliding = {null};
        helper.runAtTickTime(20, () -> {
            x[0] = still.getX();
            sliding[0] = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(1.9, 2.03, 2.5));
            sliding[0].setItem(new ItemStack(Items.MUSIC_DISC_CAT));
            sliding[0].setTumble(lying(), new Vector3f());
            sliding[0].setDeltaMovement(0.3, 0.02, 0);
            x[1] = sliding[0].getX();
        });
        helper.runAtTickTime(80, () -> {
            helper.assertTrue(still.getX() - x[0] > 0.08, "was not moved: " + (still.getX() - x[0]));
            // The one that hit gave up its speed, so it does not end far beyond the other.
            helper.assertTrue(sliding[0].getX() < still.getX() + 0.2, "went through: " + (sliding[0].getX() - still.getX()));
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void aHandFarAwayDoesNotFreezeTheGame(GameTestHelper helper) {
        floor(helper);
        HandBody.Boxes world = HandBody.blocks(helper.getLevel());
        Vec3 o = helper.absoluteVec(new Vec3(2.5, 3, 2.5));
        Vector3d shoulder = new Vector3d(o.x, o.y, o.z);
        long start = System.nanoTime();
        // An untracked controller: the world's origin, and nonsense.
        for (Vector3d wrist : new Vector3d[] {new Vector3d(), new Vector3d(Double.NaN), new Vector3d(1.0e9)}) {
            new HandBody().follow(world, wrist, HandBody.arm(new Quaternionf()), 0.3, shoulder);
        }
        helper.assertTrue(world.in(new net.minecraft.world.phys.AABB(Vec3.ZERO, o)).isEmpty(), "searched across the world");
        helper.assertTrue(System.nanoTime() - start < 500_000_000L, "took too long");
        helper.succeed();
    }

    /** Every tick, the upper disc must not be below the lower one while over it. */
    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aDiscLandingOnTheEdgeOfAnotherDoesNotGoThrough(GameTestHelper helper) {
        PlacedItem lower = setDown(helper, 2.5, 0.03, lying());
        PlacedItem[] upper = {null};
        double[] through = {0};
        helper.onEachTick(() -> {
            if (upper[0] != null && Math.abs(upper[0].getX() - lower.getX()) < 0.12
                    && Math.abs(upper[0].getZ() - lower.getZ()) < 0.08) {
                through[0] = Math.max(through[0], lower.getY() - upper[0].getY());
            }
        });
        helper.runAtTickTime(10, () -> {
            // Well off centre, so only the edges meet.
            upper[0] = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(2.66, 2.7, 2.5));
            upper[0].setItem(new ItemStack(Items.MUSIC_DISC_CAT));
            upper[0].setTumble(lying(), new Vector3f());
        });
        helper.runAtTickTime(70, () -> {
            helper.assertTrue(through[0] < 0.012, "went under by " + through[0]);
            helper.succeed();
        });
    }


    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aStruckDiscSlidesAway(GameTestHelper helper) {
        PlacedItem still = setDown(helper, 1.6, 0.03, lying());
        double[] start = {0};
        helper.runAtTickTime(20, () -> {
            start[0] = still.getX();
            PlacedItem sliding = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(1.1, 2.03, 2.5));
            sliding.setItem(new ItemStack(Items.MUSIC_DISC_CAT));
            sliding.setTumble(lying(), new Vector3f());
            sliding.setDeltaMovement(0.35, 0.01, 0);
        });
        helper.runAtTickTime(80, () -> {
            helper.assertTrue(still.getX() - start[0] > 0.5, "only moved " + (still.getX() - start[0]));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aDiscDoesNotFallThroughAMob(GameTestHelper helper) {
        floor(helper);
        net.minecraft.world.entity.animal.Pig pig =
            helper.spawnWithNoFreeWill(net.minecraft.world.entity.EntityType.PIG, new Vec3(2.5, 2, 2.5));
        PlacedItem placed = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(2.55, 4.0, 2.5));
        placed.setItem(new ItemStack(Items.MUSIC_DISC_CAT));
        placed.setTumble(lying(), new Vector3f());
        double[] deepest = {0};
        helper.onEachTick(() -> {
            double radius = pig.getBbWidth() * 0.45;
            double y = Math.max(pig.getY() + radius, Math.min(pig.getY() + pig.getBbHeight() - radius, placed.getY()));
            double distance = Math.sqrt(Math.pow(placed.getX() - pig.getX(), 2) + Math.pow(placed.getY() - y, 2)
                + Math.pow(placed.getZ() - pig.getZ(), 2));
            deepest[0] = Math.max(deepest[0], radius - distance);
        });
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(deepest[0] < 0.08, "sank into the pig by " + deepest[0]);
            helper.succeed();
        });
    }

    private static PlacedItem thrownByPlayer(GameTestHelper helper, ServerPlayer player) {
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        new Grip(false, Grip.TAKE_OUT).apply(player);
        PlacedItem placed = (PlacedItem) PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        Vec3 seen = player.getEyePosition().add(0.4, -0.2, 0);
        new Grip(false, Grip.LET_GO, new Vector3f(0.2f, 0.1f, 0f), new Vector3f(), Optional.of(seen), new Quaternionf())
            .apply(player);
        return placed;
    }

    private static Flight news(PlacedItem placed, Vec3 at, boolean done) {
        return new Flight(placed.getId(), at, lying(), new Vector3f(), new Vector3f(), done, done);
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void theThrowerSaysWhereItIsAndTheServerFollows(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        ServerPlayer stranger = helper.makeMockServerPlayerInLevel();
        stranger.moveTo(player.getX(), player.getY(), player.getZ());
        PlacedItem placed = thrownByPlayer(helper, player);
        Vec3 here = placed.position();
        helper.runAtTickTime(10, () -> {
            helper.assertTrue(placed.position().distanceTo(here) < 0.001, "the server simulated it too");
            news(placed, here.add(0.5, 0, 0), false).apply(player);
            helper.assertTrue(placed.position().distanceTo(here.add(0.5, 0, 0)) < 0.001, "not followed");
            news(placed, here, false).apply(stranger);
            helper.assertTrue(placed.getX() - here.x > 0.4, "moved by someone else");
            news(placed, here.add(50, 0, 0), false).apply(player);
            helper.assertTrue(placed.getX() - here.x < 1, "leapt across the world");
        });
        helper.runAtTickTime(12, () -> {
            double floor = floorTop(helper);
            Vec3 end = new Vec3(here.x, floor + FLAT, here.z);
            news(placed, end, true).apply(player);
        });
        helper.runAtTickTime(60, () -> {
            assertRestsFlat(helper, placed, floorTop(helper));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void theServerTakesItBackIfTheThrowerGoesQuiet(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = thrownByPlayer(helper, player);
        helper.runAtTickTime(80, () -> {
            assertRestsFlat(helper, placed, floorTop(helper));
            helper.succeed();
        });
    }

    private static final BlockPos BOX = new BlockPos(2, 2, 2);

    private static net.minecraft.world.level.block.entity.JukeboxBlockEntity box(GameTestHelper helper) {
        return (net.minecraft.world.level.block.entity.JukeboxBlockEntity)
            helper.getLevel().getBlockEntity(helper.absolutePos(BOX));
    }

    /** A player holding a disc with its middle just above the jukebox's top. */
    private static PlacedItem heldOverJukebox(GameTestHelper helper, ServerPlayer player) {
        helper.setBlock(BOX, Blocks.JUKEBOX);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        Vec3 middle = Hands.tracked(player, InteractionHand.MAIN_HAND).add(new Vec3(
            Hands.rotation(player, InteractionHand.MAIN_HAND)
                .transform(new Vector3f(HeldGrip.byTheRim().offset()))));
        Vec3 wanted = helper.absoluteVec(new Vec3(2.5, 3.12, 2.5));
        player.teleportTo(player.getX() + wanted.x - middle.x, player.getY() + wanted.y - middle.y,
            player.getZ() + wanted.z - middle.z);
        new Grip(false, Grip.TAKE_OUT).apply(player);
        return (PlacedItem) PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
    }

    private static List<PlacedItem> discsAt(GameTestHelper helper) {
        return helper.getLevel().getEntitiesOfClass(PlacedItem.class,
            new net.minecraft.world.phys.AABB(helper.absolutePos(BOX)).inflate(2), disc -> !disc.isRemoved());
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aDiscGoesInOnlyAsFarAsItIsPushed(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = heldOverJukebox(helper, player);
        double top = helper.absolutePos(BOX).getY() + 1;
        double[] start = {0};
        helper.runAtTickTime(5, () -> {
            helper.assertTrue(placed.isGuided(), "did not line up");
            helper.assertTrue(Math.abs(face(placed).y) < 0.01f, "not upright");
            helper.assertTrue(box(helper).getTheItem().isEmpty(), "went in by itself");
            start[0] = placed.getY();
            player.teleportTo(player.getX(), player.getY() - 0.05, player.getZ());
        });
        helper.runAtTickTime(10, () -> {
            helper.assertTrue(Math.abs(start[0] - placed.getY() - 0.05) < 0.01, "did not follow the push");
            // Letting go part way leaves it standing there.
            new Grip(false, Grip.LET_GO).apply(player);
        });
        helper.runAtTickTime(20, () -> {
            helper.assertTrue(placed.isFixture() && !placed.isHeld() && !placed.isRemoved(), "not left in the slot");
            helper.assertTrue(box(helper).getTheItem().isEmpty(), "the jukebox has it too");
            helper.assertTrue(placed.getY() > top - 0.02, "sank by itself");
            new Grip(false, placed.getId()).apply(player);
            helper.assertTrue(placed.isHeld() && !placed.isFixture(), "could not take it back");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void pushedRightInItPlays(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = heldOverJukebox(helper, player);
        for (int i = 0; i < 10; i++) {
            helper.runAtTickTime(5 + i * 2, () -> {
                if (!placed.isRemoved()) player.teleportTo(player.getX(), player.getY() - 0.04, player.getZ());
            });
        }
        helper.runAtTickTime(40, () -> {
            helper.assertTrue(box(helper).getTheItem().is(Items.MUSIC_DISC_CAT), "not in the jukebox");
            helper.assertTrue(box(helper).getSongPlayer().isPlaying(), "not playing");
            helper.assertTrue(placed.isRemoved() && discsAt(helper).isEmpty(), "a second copy is showing");
            helper.assertTrue(player.getMainHandItem().isEmpty() && player.getInventory().countItem(Items.MUSIC_DISC_CAT) == 0,
                "duplicated");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void itComesBackUpWhenTheSongEnds(GameTestHelper helper) {
        floor(helper);
        helper.setBlock(BOX, Blocks.JUKEBOX);
        box(helper).setTheItem(new ItemStack(Items.MUSIC_DISC_CAT));
        box(helper).getPersistentData().putBoolean(PlacedItem.BY_HAND, true);
        helper.runAtTickTime(5, () -> box(helper).getSongPlayer().stop(helper.getLevel(),
            helper.getLevel().getBlockState(helper.absolutePos(BOX))));
        helper.runAtTickTime(20, () -> {
            helper.assertTrue(box(helper).getTheItem().isEmpty(), "still inside");
            List<PlacedItem> out = discsAt(helper);
            helper.assertTrue(out.size() == 1 && out.get(0).isFixture(), "did not come up: " + out.size());
            double above = out.get(0).getY() - helper.absolutePos(BOX).getY() - 1;
            helper.assertTrue(Math.abs(above) < 0.01, "not half out: " + above);
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void onlyRecordsPushedInByHandComeUp(GameTestHelper helper) {
        floor(helper);
        helper.setBlock(BOX, Blocks.JUKEBOX);
        box(helper).setTheItem(new ItemStack(Items.MUSIC_DISC_CAT));
        helper.runAtTickTime(5, () -> box(helper).getSongPlayer().stop(helper.getLevel(),
            helper.getLevel().getBlockState(helper.absolutePos(BOX))));
        helper.runAtTickTime(20, () -> {
            helper.assertTrue(!box(helper).getTheItem().isEmpty() && discsAt(helper).isEmpty(), "a machine's record left");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void breakingTheJukeboxDropsAHalfOutDiscUnharmed(GameTestHelper helper) {
        floor(helper);
        helper.setBlock(BOX, Blocks.JUKEBOX);
        box(helper).setTheItem(new ItemStack(Items.MUSIC_DISC_CAT));
        helper.runAtTickTime(2, () -> helper.assertTrue(
            PlacedItem.popOut(helper.getLevel(), helper.absolutePos(BOX), 0f), "would not pop"));
        helper.runAtTickTime(15, () -> helper.destroyBlock(BOX));
        helper.runAtTickTime(60, () -> {
            List<PlacedItem> out = discsAt(helper);
            helper.assertTrue(out.size() == 1 && !out.get(0).isFixture(), "discs: " + out.size());
            helper.assertTrue(helper.getLevel().getEntitiesOfClass(ItemEntity.class,
                new net.minecraft.world.phys.AABB(helper.absolutePos(BOX)).inflate(4),
                drop -> drop.getItem().is(Items.MUSIC_DISC_CAT)).isEmpty(), "a second copy dropped");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void aDiscHeldTheWrongWayDoesNotLineItselfUp(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = heldOverJukebox(helper, player);
        placed.hold(player, InteractionHand.MAIN_HAND, new HeldGrip(HeldGrip.byTheRim().offset(), lying()));
        helper.runAtTickTime(20, () -> {
            helper.assertTrue(!placed.isGuided() && !placed.isFixture(), "lined up a flat disc");
            helper.assertTrue(Math.abs(face(placed).y) > 0.99f, "turned it: " + face(placed).y);
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void itComesBackAtTheAngleItWentIn(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = heldOverJukebox(helper, player);
        Vector3f[] wentIn = {null};
        for (int i = 0; i < 10; i++) {
            helper.runAtTickTime(8 + i * 2, () -> {
                if (!placed.isRemoved()) {
                    wentIn[0] = face(placed);
                    player.teleportTo(player.getX(), player.getY() - 0.04, player.getZ());
                }
            });
        }
        helper.runAtTickTime(40, () -> helper.assertTrue(
            PlacedItem.popOut(helper.getLevel(), helper.absolutePos(BOX), 45f), "would not pop"));
        helper.runAtTickTime(55, () -> {
            List<PlacedItem> out = discsAt(helper);
            helper.assertTrue(out.size() == 1, "discs: " + out.size());
            Vector3f now = face(out.get(0));
            helper.assertTrue(now.dot(wentIn[0]) > 0.99f, "turned round: " + now + " was " + wentIn[0]);
            // Grabbing it keeps that angle too.
            new Grip(false, out.get(0).getId()).apply(player);
            helper.assertTrue(out.get(0).isHeld(), "not taken");
            helper.assertTrue(face(out.get(0)).dot(now) > 0.99f, "swung round in the hand: " + face(out.get(0)));
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void aSlapCountsAndARestDoesNot(GameTestHelper helper) {
        double top = 10;
        // Quick downward hits, including one that has slowed by the last sample.
        helper.assertTrue(dev.lumaria.handson.Eject.isHit(10.35, 10.2, 10.02, top), "missed a slap");
        helper.assertTrue(dev.lumaria.handson.Eject.isHit(10.25, 10.06, 10.04, top), "missed a slap that slowed");
        helper.assertTrue(dev.lumaria.handson.Eject.isHit(10.2, 10.2, 9.8, top), "missed one that went deep");
        // Laying a hand on it, hovering, moving underneath, or lifting off.
        helper.assertTrue(!dev.lumaria.handson.Eject.isHit(10.1, 10.08, 10.05, top), "a rest popped it");
        helper.assertTrue(!dev.lumaria.handson.Eject.isHit(10.5, 10.4, 10.25, top), "popped from the air");
        helper.assertTrue(!dev.lumaria.handson.Eject.isHit(10.0, 9.9, 9.7, top), "popped from inside");
        helper.assertTrue(!dev.lumaria.handson.Eject.isHit(10.02, 10.08, 10.3, top), "lifting popped it");
        helper.succeed();
    }

    /**
     * Random grabs, passes, releases and jukebox moves with both hands. Whatever happens, once a hand has let go
     * it holds nothing, and nothing is ever held by two hands.
     */
    private static void fuzz(GameTestHelper helper, long seed) {
        ServerPlayer player = player(helper, false);
        helper.setBlock(BOX, Blocks.JUKEBOX);
        java.util.Random random = new java.util.Random(seed);
        List<PlacedItem> discs = new java.util.ArrayList<>();
        for (int i = 0; i < 2; i++) {
            PlacedItem disc = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(1.8 + i * 0.6, 2.2, 2.5));
            disc.setItem(new ItemStack(Items.MUSIC_DISC_CAT));
            disc.setTumble(lying(), new Vector3f());
            discs.add(disc);
        }
        String[] log = {""};
        for (int step = 0; step < 70; step++) {
            int at = 3 + step * 2;
            helper.runAtTickTime(at, () -> {
                InteractionHand hand = random.nextBoolean() ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
                boolean off = hand == InteractionHand.OFF_HAND;
                PlacedItem disc = discs.get(random.nextInt(discs.size()));
                Vec3 handAt = Hands.position(player, hand);
                String what;
                switch (random.nextInt(8)) {
                    case 0, 1 -> {
                        what = "grab near";
                        disc.setPos(handAt.x, handAt.y, handAt.z);
                        new Grip(off, disc.getId(), new Vector3f(), new Vector3f(),
                            random.nextBoolean() ? Optional.of(new Vec3(0.05, 0, -0.08)) : Optional.empty(),
                            new Quaternionf()).apply(player);
                    }
                    case 2 -> {
                        what = "grab far";
                        new Grip(off, disc.getId()).apply(player);
                    }
                    case 3, 4 -> {
                        what = "let go";
                        boolean seen = random.nextBoolean();
                        Vec3 spot = handAt.add(0.1, 0, 0);
                        new Grip(off, Grip.LET_GO, new Vector3f(random.nextFloat() * 0.3f, 0.05f, 0),
                            new Vector3f(), seen ? Optional.of(spot) : Optional.empty(), new Quaternionf()).apply(player);
                        helper.assertTrue(PhysicsEntity.inHand(player, hand) == null, "[" + log[0] + " -> let go] still held");
                    }
                    case 5 -> {
                        what = "take out";
                        if (player.getItemInHand(hand).isEmpty()) {
                            player.setItemInHand(hand, new ItemStack(Items.MUSIC_DISC_CAT));
                        }
                        new Grip(off, Grip.TAKE_OUT).apply(player);
                    }
                    case 6 -> {
                        what = "put away";
                        new Grip(off, Grip.PUT_AWAY).apply(player);
                    }
                    default -> {
                        what = "move over the jukebox";
                        Vec3 over = helper.absoluteVec(new Vec3(2.5, 3.1, 2.5));
                        disc.setPos(over.x, over.y, over.z);
                    }
                }
                log[0] = (log[0].length() > 400 ? "" : log[0] + " > ") + (off ? "L " : "R ") + what;
                PlacedItem[] held = {null, null};
                for (PlacedItem other : discs) {
                    helper.assertTrue(!(other.isHeldBy(player, InteractionHand.MAIN_HAND)
                        && other.isHeldBy(player, InteractionHand.OFF_HAND)), "[" + log[0] + "] held by two hands");
                }
            });
        }
        helper.runAtTickTime(160, helper::succeed);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fuzzOne(GameTestHelper helper) {
        fuzz(helper, 1);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fuzzTwo(GameTestHelper helper) {
        fuzz(helper, 2);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fuzzThree(GameTestHelper helper) {
        fuzz(helper, 3);
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fuzzFour(GameTestHelper helper) {
        fuzz(helper, 4);
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void aTapRightAfterPushingInDoesNotPopIt(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = heldOverJukebox(helper, player);
        for (int i = 0; i < 10; i++) {
            helper.runAtTickTime(5 + i * 2, () -> {
                if (!placed.isRemoved()) player.teleportTo(player.getX(), player.getY() - 0.04, player.getZ());
            });
        }
        helper.runAtTickTime(32, () -> {
            helper.assertTrue(box(helper).getTheItem().is(Items.MUSIC_DISC_CAT), "not in");
            // The hand is still coming down: the hit lands a tick or two after it went in.
            dev.lumaria.handson.Eject.pop(helper.getLevel(), helper.absolutePos(BOX), player.getUUID(), 0f);
            helper.assertTrue(box(helper).getTheItem().is(Items.MUSIC_DISC_CAT), "popped straight back out");
            helper.assertTrue(box(helper).getSongPlayer().isPlaying(), "stopped");
        });
        helper.runAtTickTime(70, () -> {
            dev.lumaria.handson.Eject.pop(helper.getLevel(), helper.absolutePos(BOX), player.getUUID(), 0f);
            helper.assertTrue(box(helper).getTheItem().isEmpty() && !box(helper).getSongPlayer().isPlaying(),
                "a real hit later did not pop it and stop the song");
            helper.assertTrue(dev.lumaria.handson.Eject.pendingStops(helper.getLevel(), helper.absolutePos(BOX)) > 0, "no second stop waiting");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void theStopIsRepeatedAndAlsoWhenTheJukeboxBreaks(GameTestHelper helper) {
        floor(helper);
        helper.setBlock(BOX, Blocks.JUKEBOX);
        box(helper).setTheItem(new ItemStack(Items.MUSIC_DISC_CAT));
        helper.runAtTickTime(3, () -> {
            helper.assertTrue(PlacedItem.popOut(helper.getLevel(), helper.absolutePos(BOX), 0f), "would not pop");
            helper.assertTrue(dev.lumaria.handson.Eject.pendingStops(helper.getLevel(), helper.absolutePos(BOX)) > 0, "no repeat scheduled");
        });
        helper.runAtTickTime(25, () -> {
            helper.assertTrue(dev.lumaria.handson.Eject.pendingStops(helper.getLevel(), helper.absolutePos(BOX)) == 0, "repeat never fired");
            helper.destroyBlock(BOX);
        });
        helper.runAtTickTime(30, () -> {
            helper.assertTrue(dev.lumaria.handson.Eject.pendingStops(helper.getLevel(), helper.absolutePos(BOX)) > 0, "no stop on breaking");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void statsScaleAndStayInRange(GameTestHelper helper) {
        helper.assertTrue(Math.abs(Stats.DEFAULT.speedScale() - 1.0) < 1.0e-9, "normal speed is not 1");
        helper.assertTrue(Math.abs(Stats.DEFAULT.strengthScale() - 1.0) < 1.0e-9, "normal strength is not 1");
        helper.assertTrue(Math.abs(new Stats(10, 10).strengthScale() - 16) < 0.01, "strength 10 should be 16 times");
        helper.assertTrue(Math.abs(new Stats(1, 1).strengthScale() - 0.1) < 0.02, "strength 1 should be a tenth");
        Stats wild = new Stats(99, -5);
        helper.assertTrue(wild.speed() == 10 && wild.strength() == 1, "out of range stats were not held: " + wild);
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aServerLimitCapsStatsAndSpeed(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        int before = HandsConfig.maxStat;
        try {
            HandsConfig.maxStat = 7;
            Stats.apply(player, new Stats(10, 10));
            helper.assertTrue(Stats.of(player).equals(new Stats(7, 7)), "not held to 7: " + Stats.of(player));
            var speed = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.MOVEMENT_SPEED);
            helper.assertTrue(speed.getModifiers().stream().anyMatch(m -> m.id().getPath().equals("speed_stat")
                && Math.abs(m.amount() - (new Stats(7, 7).speedScale() - 1)) < 1.0e-9), "speed not applied from the capped value");
            HandsConfig.maxStat = 10;
            Stats.apply(player, new Stats(3, 9));
            helper.assertTrue(Stats.of(player).equals(new Stats(3, 9)), "lost their own settings: " + Stats.of(player));
        } finally {
            HandsConfig.maxStat = before;
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void holdingAHandStopsFallDamageOnlyWhileHeld(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        new Hold(0, true, Optional.empty()).apply(player);
        player.fallDistance = 6;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.tick.PlayerTickEvent.Post(player));
        helper.assertTrue(player.fallDistance == 0, "still counting a fall while holding");
        new Hold(0, false, Optional.empty()).apply(player);
        player.fallDistance = 6;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.tick.PlayerTickEvent.Post(player));
        helper.assertTrue(player.fallDistance == 6, "let go but still safe");
        // Nonsense hands are ignored, and do not make anyone fall-proof.
        new Hold(9, true, Optional.empty()).apply(player);
        new Hold(-1, true, Optional.empty()).apply(player);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.tick.PlayerTickEvent.Post(player));
        helper.assertTrue(player.fallDistance == 6, "a made-up hand made them fall-proof");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void withoutShipsEverythingIsPlainBlocks(GameTestHelper helper) {
        floor(helper);
        helper.assertTrue(Ships.frames() == null, "a ship plug-in is already registered");
        Vec3 onTop = helper.absoluteVec(new Vec3(2.5, 2.04, 2.5));
        Ships.Anchor anchor = Ships.find(helper.getLevel(), onTop, 0.1);
        helper.assertTrue(anchor != null && anchor.ship() == null && anchor.handle() == null, "no plain surface found: " + anchor);
        helper.assertTrue(Ships.find(helper.getLevel(), helper.absoluteVec(new Vec3(2.5, 3.5, 2.5)), 0.1) == null, "found one in the air");
        helper.assertTrue(Ships.world(helper.getLevel(), anchor).distanceTo(onTop) < 1.0e-9, "plain anchor moved");
        helper.assertTrue(!Ships.standingOn(helper.makeMockServerPlayerInLevel(), java.util.UUID.randomUUID()), "standing on a ship that is not there");
        helper.assertTrue(Ships.handle(helper.getLevel(), helper.absolutePos(new BlockPos(2, 1, 2))).ship() == null, "a ship from nowhere");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aShipPlugInIsAskedAboutHandles(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        java.util.List<String> asked = new java.util.ArrayList<>();
        Ships.use(new dev.lumaria.handson.api.ShipFrames() {
            public Ships.Anchor find(net.minecraft.world.level.Level l, Vec3 hand, double r) { return null; }
            public java.util.UUID shipAt(net.minecraft.world.level.Level l, BlockPos p) { return null; }
            public Vec3 world(net.minecraft.world.level.Level l, java.util.UUID s, Vec3 v) { return v; }
            public Vec3 local(net.minecraft.world.level.Level l, java.util.UUID s, Vec3 v) { return v; }
            public boolean standingOn(net.minecraft.world.entity.Entity e, java.util.UUID s) { return false; }
            public void holdHandle(ServerPlayer p, InteractionHand h, BlockPos handle, float reach) {
                asked.add(h + " " + (handle == null ? "let go" : "held") + " " + reach);
            }
        });
        try {
            new Hold(1, true, Optional.of(BlockPos.ZERO)).apply(player);
            new Hold(3, true, Optional.empty(), 1.8f).apply(player);
            // The pushing hand (2) is nothing to do with ships.
            new Hold(2, true, Optional.empty()).apply(player);
            helper.assertTrue(asked.size() == 2, "asked " + asked);
            helper.assertTrue(asked.get(0).startsWith("OFF_HAND"), "wrong hand: " + asked.get(0));
            // A made-up block is not a handle, so it is not passed on as one.
            helper.assertTrue(asked.get(0).contains("let go"), "an ordinary block was treated as a handle: " + asked.get(0));
            helper.assertTrue(asked.get(1).startsWith("MAIN_HAND") && asked.get(1).endsWith("1.8"), "reach lost: " + asked.get(1));
        } finally {
            Ships.use(null);
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void surfacesFindSolidBlocksAndNotAir(GameTestHelper helper) {
        floor(helper);
        helper.assertTrue(Surfaces.touch(helper.getLevel(), helper.absoluteVec(new Vec3(2.5, 2.05, 2.5)), 0.1) != null, "missed the floor");
        helper.assertTrue(Surfaces.touch(helper.getLevel(), helper.absoluteVec(new Vec3(2.5, 4.5, 2.5)), 0.1) == null, "touched the air");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void climbingStaminaSpendsAndComesBack(GameTestHelper helper) {
        // Climbing: two blocks up and the hands slip; hanging still on both arms wins it back.
        double tired = 0;
        for (int tick = 0; tick < 100; tick++) tired = dev.lumaria.handson.ClimbRules.climbed(tired, 0.05, 2, false, false);
        helper.assertTrue(dev.lumaria.handson.ClimbRules.slips(tired), "climbed forever");
        helper.assertTrue(!dev.lumaria.handson.ClimbRules.slips(1.9), "slipped too early");
        double rested = tired;
        for (int tick = 0; tick < 200; tick++) rested = dev.lumaria.handson.ClimbRules.climbed(rested, 0, 2, true, false);
        helper.assertTrue(rested == 0, "hanging still does not rest the hands: " + rested);
        helper.assertTrue(dev.lumaria.handson.ClimbRules.climbed(1.0, 0, 1, false, false) == 1.0, "rested while moving");
        helper.assertTrue(dev.lumaria.handson.ClimbRules.climbed(1.0, -0.3, 1, false, false) == 1.0, "going down tired the hands");
        helper.assertTrue(dev.lumaria.handson.ClimbRules.climbed(1.0, 0, 2, false, true) < 1.0, "feet on the ground do not rest the hands");
        helper.assertTrue(dev.lumaria.handson.ClimbRules.climbed(1.0, 0, 0, false, false) < 1.0, "letting go does not rest the hands");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aSmoothWallHasNothingToHoldButEdgesAndStairsDo(GameTestHelper helper) {
        for (int x = 0; x < 5; x++) for (int y = 1; y < 5; y++) helper.setBlock(new BlockPos(x, y, 3), Blocks.STONE);
        Vec3 wall = new Vec3(0, 0, -1);
        net.minecraft.world.level.Level level = helper.getLevel();
        Vec3 flat = helper.absoluteVec(new Vec3(2.5, 2.5, 2.99));
        helper.assertTrue(!dev.lumaria.handson.Holds.rough(level, flat, wall), "a flat wall counted as rough");
        helper.setBlock(new BlockPos(2, 3, 3), Blocks.AIR);
        helper.assertTrue(!dev.lumaria.handson.Holds.rough(level, flat, wall), "a gap far from the hand was a hold");
        Vec3 nearGap = helper.absoluteVec(new Vec3(2.5, 2.9, 2.99));
        helper.assertTrue(dev.lumaria.handson.Holds.rough(level, nearGap, wall), "a gap beside the hand is a hold");
        helper.setBlock(new BlockPos(2, 3, 3), Blocks.STONE);
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.STONE_STAIRS);
        helper.assertTrue(dev.lumaria.handson.Holds.rough(level, flat, wall), "stairs are a hold");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void theBlockListsDecideWhatCanBeHeld(GameTestHelper helper) {
        Vec3 wall = new Vec3(0, 0, -1);
        net.minecraft.world.level.Level level = helper.getLevel();
        Vec3 at = helper.absoluteVec(new Vec3(2.5, 2.5, 2.99));
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.STONE);
        helper.assertTrue(!dev.lumaria.handson.Holds.rough(level, at, wall), "plain stone was a hold");
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.COBBLESTONE);
        helper.assertTrue(dev.lumaria.handson.Holds.rough(level, at, wall), "cobblestone was not a hold");
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.CHAIN);
        helper.assertTrue(dev.lumaria.handson.Holds.rough(level, at, wall), "a chain was not a hold");
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.LADDER);
        helper.assertTrue(dev.lumaria.handson.Holds.effortless(level, helper.absolutePos(new BlockPos(2, 2, 3))), "a ladder tires the hands");
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.VINE);
        helper.assertTrue(dev.lumaria.handson.Holds.effortless(level, helper.absolutePos(new BlockPos(2, 2, 3))), "vines tire the hands");
        helper.assertTrue(!dev.lumaria.handson.Holds.effortless(level, helper.absolutePos(new BlockPos(2, 1, 3))), "stone counted as effortless");
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.OAK_LOG);
        helper.assertTrue(dev.lumaria.handson.Holds.rough(level, at, wall), "a log was not a hold");
        // Slippery wins, even next to a gap.
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.PACKED_ICE);
        helper.setBlock(new BlockPos(2, 3, 3), Blocks.AIR);
        Vec3 nearGap = helper.absoluteVec(new Vec3(2.5, 2.9, 2.99));
        helper.assertTrue(!dev.lumaria.handson.Holds.rough(level, nearGap, wall), "ice was a hold");
        helper.setBlock(new BlockPos(2, 2, 3), Blocks.POLISHED_ANDESITE);
        helper.assertTrue(!dev.lumaria.handson.Holds.rough(level, nearGap, wall), "polished stone was a hold");
        helper.succeed();
    }

    /** Not a check of behaviour: it times the work so a slowdown shows up as a failure. */
    @GameTest(template = "empty")
    public static void theHandAndTheDiscsStayCheap(GameTestHelper helper) {
        for (int x = 0; x < 6; x++) for (int y = 1; y < 4; y++) helper.setBlock(new BlockPos(x, y, 4), Blocks.STONE_STAIRS);
        net.minecraft.world.level.Level level = helper.getLevel();
        var boxes = dev.lumaria.handson.api.HandBody.blocks(level);
        var hand = new dev.lumaria.handson.api.HandBody();
        var parts = dev.lumaria.handson.api.HandBody.arm(new Quaternionf());
        Vec3 base = helper.absoluteVec(new Vec3(2.5, 2.2, 3.2));
        org.joml.Vector3d home = new org.joml.Vector3d(base.x, base.y - 0.3, base.z - 0.4);
        long began = System.nanoTime();
        for (int frame = 0; frame < 2000; frame++) {
            double sway = Math.sin(frame * 0.05) * 0.5;
            hand.follow(boxes, new org.joml.Vector3d(base.x + sway, base.y, base.z + 0.4 + Math.cos(frame * 0.07) * 0.5), parts, 0.015, home);
        }
        double handMicros = (System.nanoTime() - began) / 1000.0 / 2000;
        var uncached = (dev.lumaria.handson.api.DiscBody.Solids) (x, y, z) -> {
            BlockPos here = BlockPos.containing(x, y, z);
            for (BlockPos check : new BlockPos[] {here, here.below()}) {
                for (var box : level.getBlockState(check).getCollisionShape(level, check).toAabbs()) {
                    var placed = box.move(check);
                    if (placed.contains(x, y, z)) return placed;
                }
            }
            return null;
        };
        StringBuilder out = new StringBuilder("Hands On timing: hand follow " + handMicros + " us a frame");
        double worst = 0;
        for (int count : new int[] {1, 3, 12}) {
            for (boolean remembering : new boolean[] {false, true}) {
                java.util.List<dev.lumaria.handson.api.DiscBody> discs = new java.util.ArrayList<>();
                for (int i = 0; i < count; i++) {
                    var disc = dev.lumaria.handson.api.DiscBody.disc();
                    disc.position.set(base.x + i * 0.4, base.y + 1.2, base.z - 1.5);
                    disc.velocity.set(0.02, 0.05, 0.1);
                    discs.add(disc);
                }
                var solids = remembering ? dev.lumaria.handson.api.PhysicsEntity.solidsOf(level) : uncached;
                began = System.nanoTime();
                for (int tick = 0; tick < 60; tick++) dev.lumaria.handson.api.DiscBody.simulate(discs, solids);
                double micros = (System.nanoTime() - began) / 1000.0 / 60;
                out.append("\n  ").append(count).append(" discs, ").append(remembering ? "remembering blocks" : "looking up each time")
                    .append(": ").append(Math.round(micros)).append(" us a tick");
                if (remembering && count <= 3) worst = Math.max(worst, micros);
            }
        }
        System.out.println(out);
        helper.assertTrue(handMicros < 2000, "the hand takes " + handMicros + " us a frame");
        helper.assertTrue(worst < 3000, "a few discs take " + worst + " us a tick");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void everyKindOfItemGetsItsOwnShape(GameTestHelper helper) {
        var disc = dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.MUSIC_DISC_CAT));
        var sword = dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.DIAMOND_SWORD));
        var pick = dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.IRON_PICKAXE));
        var block = dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.STONE));
        var small = dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.APPLE));
        helper.assertTrue(disc == dev.lumaria.handson.api.ObjectShape.DISC, "disc");
        helper.assertTrue(sword == dev.lumaria.handson.api.ObjectShape.TOOL && pick == sword, "tools");
        helper.assertTrue(block == dev.lumaria.handson.api.ObjectShape.BLOCK, "blocks");
        helper.assertTrue(small == dev.lumaria.handson.api.ObjectShape.SMALL, "small things");
        // Bigger things sit further out in the hand, and a block is thick.
        helper.assertTrue(sword.rim() > disc.rim() && sword.rim() > small.rim(), "rims");
        helper.assertTrue(block.halfThick() > 5 * disc.halfThick(), "a block is thick");
        helper.assertTrue(disc.bound() == 0.4, "the disc's box changed: " + disc.bound());
        helper.succeed();
    }

    private static PlacedItem dropped(GameTestHelper helper, ItemStack stack, double height) {
        floor(helper);
        PlacedItem placed = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(2.5, 2 + height, 2.5));
        placed.setItem(stack);
        return placed;
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aToolAndABlockFallAndRestOnTheFloor(GameTestHelper helper) {
        PlacedItem sword = dropped(helper, new ItemStack(Items.DIAMOND_SWORD), 1.0);
        PlacedItem stone = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(4.5, 3.0, 2.5));
        stone.setItem(new ItemStack(Items.STONE));
        helper.runAtTickTime(150, () -> {
            double top = floorTop(helper);
            double swordLow = sword.getY() - top;
            double stoneLow = stone.getY() - top;
            helper.assertTrue(swordLow > 0.0 && swordLow < 0.35, "the sword rests at " + swordLow);
            helper.assertTrue(stoneLow > 0.08 && stoneLow < 0.3, "the block rests at " + stoneLow);
            helper.assertTrue(!sword.isRemoved() && !stone.isRemoved(), "something vanished");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void aSwordCanBeTakenOutAndHeldAtItsOwnDistance(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIAMOND_SWORD));
        new Grip(false, Grip.TAKE_OUT).apply(player);
        helper.assertTrue(player.getMainHandItem().isEmpty(), "the sword stayed in the hand");
        PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        helper.assertTrue(held != null, "nothing held");
        helper.assertTrue(held.heldGrip().offset().distance(dev.lumaria.handson.api.ObjectShape.TOOL.grip().offset()) < 1.0e-4, "held in the wrong place");
        // Put a jukebox in reach: a sword is not a record.
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.JUKEBOX);
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void onlyRecordsGoIntoJukeboxes(GameTestHelper helper) {
        floor(helper);
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.JUKEBOX);
        PlacedItem sword = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(2.5, 3.1, 2.5));
        sword.setItem(new ItemStack(Items.DIAMOND_SWORD));
        helper.runAtTickTime(60, () -> {
            var box = (net.minecraft.world.level.block.entity.JukeboxBlockEntity) helper.getBlockEntity(new BlockPos(2, 2, 2));
            helper.assertTrue(box.getTheItem().isEmpty(), "a sword went into a jukebox");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void aToolSitsAsTheGameDrawsAHandheldItem(GameTestHelper helper) {
        var grip = dev.lumaria.handson.api.ObjectShape.TOOL.grip();
        // The sprite's tip direction, handle to tip, in the controller's frame (the extra half turn is the "fixed" display's).
        Quaternionf drawn = new Quaternionf(grip.turn()).rotateY((float) Math.PI);
        Vector3f tip = drawn.transform(new Vector3f(1, 1, 0).normalize());
        System.out.println("Hands On tool tip in the controller frame: " + tip + " middle " + grip.offset());
        // In this frame the game's own handheld tool points along the controller's forward axis (y), a little up.
        helper.assertTrue(tip.y > 0.8, "the blade does not point forward: " + tip);
        // The hand is on the handle: the sprite's handle point, turned as the object is, is at the controller.
        float size = dev.lumaria.handson.api.ObjectShape.TOOL.size();
        Vector3f handle = grip.turn().transform(new Vector3f(size * 0.28f, -size * 0.28f, 0f)).add(grip.offset());
        helper.assertTrue(handle.length() < 1.0e-4, "the hand is not at the handle: " + handle);
        // A stick is held like a tool too, and things from other mods can be told which shape they are by tag.
        helper.assertTrue(dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.STICK)) == dev.lumaria.handson.api.ObjectShape.TOOL, "a stick");
        helper.assertTrue(dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.FISHING_ROD)) == dev.lumaria.handson.api.ObjectShape.TOOL, "a rod");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aHeldObjectBecomesTheRealItemToBeUsedAndBack(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
        sword.setDamageValue(37);
        sword.set(net.minecraft.core.component.DataComponents.CUSTOM_NAME, net.minecraft.network.chat.Component.literal("Old Faithful"));
        player.setItemInHand(InteractionHand.MAIN_HAND, sword.copy());
        new Grip(false, Grip.TAKE_OUT).apply(player);
        helper.assertTrue(player.getMainHandItem().isEmpty() && PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND) != null, "not held");
        // The trigger: it comes into the hand, with everything it had, and the object is gone.
        new Grip(false, Grip.PUT_IN_HAND).apply(player);
        helper.assertTrue(ItemStack.matches(player.getMainHandItem(), sword), "the item changed on the way: " + player.getMainHandItem());
        helper.assertTrue(PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND) == null, "the object is still there");
        helper.assertTrue(helper.getLevel().getEntitiesOfClass(PlacedItem.class, player.getBoundingBox().inflate(6)).isEmpty(), "a copy was left behind");
        // Done with it: back to an object, unchanged.
        new Grip(false, Grip.TAKE_OUT).apply(player);
        PhysicsEntity again = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        helper.assertTrue(again instanceof PlacedItem placed && ItemStack.matches(placed.getItem(), sword), "it did not come back whole");
        helper.assertTrue(player.getMainHandItem().isEmpty(), "the hand kept a copy");
        // With nothing held there is nothing to bring.
        new Grip(false, Grip.LET_GO).apply(player);
        new Grip(false, Grip.PUT_IN_HAND).apply(player);
        helper.assertTrue(player.getMainHandItem().isEmpty(), "an item came from nowhere");
        helper.succeed();
    }

    private static ServerPlayer mirrored(GameTestHelper helper, ItemStack stack) {
        ServerPlayer player = player(helper, false);
        PhysicsEntity.MIRROR_TEST_PLAYERS.add(player.getUUID());
        player.setItemInHand(InteractionHand.MAIN_HAND, stack.copy());
        new Grip(false, Grip.TAKE_OUT).apply(player);
        return player;
    }

    @GameTest(template = "empty")
    public static void theRealItemStaysInTheHandWhileTheObjectIsHeldAndGoesWhenLetGo(GameTestHelper helper) {
        try {
            ItemStack sword = new ItemStack(Items.DIAMOND_SWORD);
            sword.setDamageValue(12);
            ServerPlayer player = mirrored(helper, sword);
            PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
            helper.assertTrue(held != null && held.isMirrored(), "not mirrored");
            helper.assertTrue(ItemStack.matches(player.getMainHandItem(), sword), "the real item is not in the hand");
            helper.assertTrue(held.shouldBeSaved() == false, "a mirrored object would be saved as a second copy");
            new Grip(false, Grip.LET_GO).apply(player);
            helper.assertTrue(player.getMainHandItem().isEmpty(), "the hand kept the item after letting go");
            helper.assertTrue(held.isAlive() && held instanceof PlacedItem free && ItemStack.matches(free.getItem(), sword), "it did not come back whole");
            helper.assertTrue(!held.isMirrored(), "still mirrored");
            helper.succeed();
        } finally {
            PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
        }
    }

    @GameTest(template = "empty")
    public static void blocksFoodAndBowsAreObjectsButMenusAreNot(GameTestHelper helper) {
        helper.assertTrue(HandsOn.canBeObject(new ItemStack(Items.DIRT)), "a block is not an object");
        helper.assertTrue(HandsOn.canBeObject(new ItemStack(Items.APPLE)), "food is not an object");
        helper.assertTrue(HandsOn.canBeObject(new ItemStack(Items.BOW)), "a bow is not an object");
        helper.assertTrue(HandsOn.canBeObject(new ItemStack(Items.CROSSBOW)), "a crossbow is not an object");
        helper.assertTrue(!HandsOn.canBeObject(new ItemStack(Items.PAPER)), "paper became an object");
        helper.assertTrue(!HandsOn.canBeObject(new ItemStack(HandsOn.STATS_ITEM.get())), "the stats menu item became an object");
        ServerPlayer player = player(helper, false);
        PhysicsEntity.MIRROR_TEST_PLAYERS.add(player.getUUID());
        try {
            player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COOKED_BEEF));
            new Grip(false, Grip.TAKE_OUT).apply(player);
            PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
            helper.assertTrue(held != null && held.isMirrored() && player.getMainHandItem().is(Items.COOKED_BEEF), "food not held with the real item");
            // Eaten: the object goes with it.
            player.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(held.isRemoved() || held instanceof PlacedItem p && p.getItem().isEmpty(), "the eaten object is still there");
                PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
                helper.succeed();
            });
        } catch (RuntimeException e) {
            PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
            throw e;
        }
    }

    @GameTest(template = "empty")
    public static void anObjectTakenTheVisorWayHasItsGripAndSize(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_SWORD));
        Quaternionf turn = new Quaternionf().rotationXYZ(0.3f, -0.4f, 0.2f).normalize();
        new Grip(false, Grip.TAKE_OUT, new Vector3f(), new Vector3f(), Optional.of(new Vec3(0.1, 0.2, -0.3)), turn, 0.8f, true)
            .apply(player);
        PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        helper.assertTrue(held != null, "not held");
        helper.assertTrue(held.heldGrip().offset().distance(0.1f, 0.2f, -0.3f) < 1e-4f, "not held where Visor holds it");
        helper.assertTrue(held instanceof PlacedItem p && p.isAtVisorGrip(), "not marked as held the Visor way");
        helper.assertTrue(Math.abs(held.heldGrip().turn().dot(turn)) > 0.9999f, "not turned the way Visor turns it");
        helper.assertTrue(Math.abs(held.shape().size() - 0.8f) < 1e-4f, "wrong size: " + held.shape().size());
        double wider = held.shape().halfWidth() / dev.lumaria.handson.api.ObjectShape.TOOL.halfWidth();
        helper.assertTrue(Math.abs(wider - 0.8 / 0.5) < 1e-3, "its plate did not grow with it: " + wider);
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aPulledObjectArrivesTheVisorWay(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        placed.setItem(new ItemStack(Items.IRON_SWORD));
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        placed.setPos(hand.x + 1.5, hand.y, hand.z);
        Quaternionf turn = new Quaternionf().rotationY(0.7f);
        new Grip(false, placed.getId(), new Vector3f(), new Vector3f(), Optional.of(new Vec3(0, 0.1, -0.2)), turn, 0.9f)
            .apply(player);
        helper.runAfterDelay(40, () -> {
            helper.assertTrue(placed.isHeldBy(player, InteractionHand.MAIN_HAND), "did not arrive");
            helper.assertTrue(placed.heldGrip().offset().distance(0f, 0.1f, -0.2f) < 1e-4f, "not held the Visor way");
            helper.assertTrue(Math.abs(placed.shape().size() - 0.9f) < 1e-4f, "wrong size");
            helper.assertTrue(!placed.isAtVisorGrip(), "marked as the Visor way though the player touched it elsewhere");
            helper.succeed();
        });
    }

    private static net.minecraft.world.entity.decoration.ItemFrame frameAtHand(GameTestHelper helper, ServerPlayer player) {
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        BlockPos at = BlockPos.containing(hand);
        helper.getLevel().setBlockAndUpdate(at.south(), net.minecraft.world.level.block.Blocks.STONE.defaultBlockState());
        var frame = new net.minecraft.world.entity.decoration.ItemFrame(helper.getLevel(), at,
            net.minecraft.core.Direction.NORTH);
        helper.getLevel().addFreshEntity(frame);
        return frame;
    }

    @GameTest(template = "empty")
    public static void anObjectLetGoAtAFrameGoesIn(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        var frame = frameAtHand(helper, player);
        PlacedItem placed = spawn(helper);
        placed.setItem(new ItemStack(Items.IRON_SWORD));
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        placed.setPos(hand.x, hand.y, hand.z);
        new Grip(false, placed.getId()).apply(player);
        helper.assertTrue(placed.isHeldBy(player, InteractionHand.MAIN_HAND), "not held");
        Vec3 front = frame.position().add(0, 0, -0.1);
        new Grip(false, Grip.LET_GO, new Vector3f(), new Vector3f(), Optional.of(front), new Quaternionf()).apply(player);
        helper.assertTrue(frame.getItem().is(Items.IRON_SWORD), "the frame did not take it");
        helper.assertTrue(placed.isRemoved(), "the object is still there as well");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aFreeHandTakesWhatHangsInAFrame(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        var frame = frameAtHand(helper, player);
        frame.setItem(new ItemStack(Items.IRON_PICKAXE));
        new Grip(false, frame.getId()).apply(player);
        PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        helper.assertTrue(held instanceof PlacedItem object && object.getItem().is(Items.IRON_PICKAXE), "nothing taken out");
        helper.assertTrue(frame.getItem().isEmpty(), "the frame still has it");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aFullFrameTakesNothingMore(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        var frame = frameAtHand(helper, player);
        frame.setItem(new ItemStack(Items.IRON_PICKAXE));
        PlacedItem placed = spawn(helper);
        placed.setItem(new ItemStack(Items.IRON_SWORD));
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        placed.setPos(hand.x, hand.y, hand.z);
        new Grip(false, placed.getId()).apply(player);
        new Grip(false, Grip.LET_GO, new Vector3f(), new Vector3f(), Optional.of(frame.position().add(0, 0, -0.1)),
            new Quaternionf()).apply(player);
        helper.assertTrue(frame.getItem().is(Items.IRON_PICKAXE), "the frame's item was replaced");
        helper.assertTrue(!placed.isRemoved(), "the object vanished into a full frame");
        helper.succeed();
    }

    private static BlockPos shelfNear(GameTestHelper helper) {
        BlockPos at = helper.absolutePos(new BlockPos(3, 2, 3));
        helper.getLevel().setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.CHISELED_BOOKSHELF.defaultBlockState()
            .setValue(net.minecraft.world.level.block.HorizontalDirectionalBlock.FACING, net.minecraft.core.Direction.NORTH));
        return at;
    }

    @GameTest(template = "empty")
    public static void aBookLetGoAtAShelfIsNotSlottedAnyMore(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        BlockPos at = shelfNear(helper);
        PlacedItem placed = spawn(helper);
        placed.setItem(new ItemStack(Items.BOOK));
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        placed.setPos(hand.x, hand.y, hand.z);
        new Grip(false, placed.getId()).apply(player);
        Vec3 front = new Vec3(at.getX() + 0.2, at.getY() + 0.75, at.getZ() - 0.1);
        new Grip(false, Grip.LET_GO, new Vector3f(), new Vector3f(), Optional.of(front), new Quaternionf()).apply(player);
        var shelf = (net.minecraft.world.level.block.entity.ChiseledBookShelfBlockEntity) helper.getLevel().getBlockEntity(at);
        helper.assertTrue(shelf.isEmpty(), "the book was slotted");
        helper.assertTrue(!placed.isRemoved(), "the book is gone");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 260)
    public static void booksDroppedAnyWayIntoARecessStayInIt(GameTestHelper helper) {
        BlockPos at = shelfNear(helper);
        var level = helper.getLevel();
        java.util.Random random = new java.util.Random(7);
        double[][] spots = {{0.22, 0.8}, {0.5, 0.8}, {0.78, 0.8}, {0.22, 0.3}, {0.5, 0.3}, {0.78, 0.3}};
        PlacedItem[] books = new PlacedItem[spots.length];
        for (int i = 0; i < spots.length; i++) {
            books[i] = spawn(helper);
            books[i].setItem(new ItemStack(Items.BOOK));
            books[i].setPos(at.getX() + spots[i][0], at.getY() + spots[i][1], at.getZ() + 0.19);
            // Any way up: tipped over, on its back, on its end.
            Quaternionf turn = new Quaternionf().rotationXYZ(random.nextFloat() * 6.28f, random.nextFloat() * 6.28f, random.nextFloat() * 6.28f);
            books[i].setTumble(turn, new Vector3f());
        }
        helper.runAfterDelay(200, () -> {
            for (int i = 0; i < books.length; i++) {
                PlacedItem book = books[i];
                double floor = at.getY() + (spots[i][1] > 0.5 ? 9 : 1) / 16.0;
                double depth = dev.lumaria.handson.Sockets.depthInShelf(level, book.position());
                helper.assertTrue(depth > 0, "book " + i + " ended outside the recess at " + book.position().subtract(at.getX(), at.getY(), at.getZ()));
                helper.assertTrue(book.getY() > floor && book.getY() < floor + 0.3,
                    "book " + i + " is at height " + (book.getY() - floor) + " above its board");
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void aHeldBookCannotBePushedIntoTheWallsOfAShelf(GameTestHelper helper) {
        BlockPos at = shelfNear(helper);
        var level = helper.getLevel();
        var shelfBoxes = dev.lumaria.handson.api.Collide.boxes(level, at, level.getBlockState(at));
        // A book held by its rim, the hand reaching into the top left recess, then pushed hard into the post and the middle board.
        var shape = dev.lumaria.handson.api.ObjectShape.book(1);
        var grip = dev.lumaria.handson.api.HeldGrip.byTheRim(shape);
        double[][] goals = {{0.93, 0.75, 0.2}, {0.5, 0.55, 0.15}, {0.5, 0.97, 0.15}, {0.5, 0.75, 0.5}};
        for (double[] g : goals) {
            var body = new dev.lumaria.handson.api.HandBody();
            Vec3 home = new Vec3(at.getX() + 0.5, at.getY() + 0.7, at.getZ() - 0.5);
            var parts = dev.lumaria.handson.api.HandBody.arm(new Quaternionf());
            dev.lumaria.handson.api.HandBody.addDisc(parts, new Quaternionf(), grip, shape);
            org.joml.Vector3d found = body.follow(dev.lumaria.handson.api.HandBody.blocks(level),
                new org.joml.Vector3d(at.getX() + g[0], at.getY() + g[1], at.getZ() + g[2]), parts, 5.0,
                new org.joml.Vector3d(home.x, home.y, home.z));
            // No corner, edge or face middle of the book is inside any part of the shelf.
            org.joml.Quaternionf turned = new Quaternionf().mul(grip.turn());
            Vector3f middle = new Quaternionf().transform(new Vector3f(grip.offset()));
            for (int sx = -1; sx <= 1; sx++) for (int sy = -1; sy <= 1; sy++) for (int sz = -1; sz <= 1; sz++) {
                Vector3f corner = turned.transform(new Vector3f((float) (sx * shape.halfWidth()), (float) (sy * shape.halfHeight()),
                    (float) (sz * shape.halfThick())));
                double px = found.x + middle.x + corner.x, py = found.y + middle.y + corner.y, pz = found.z + middle.z + corner.z;
                for (var box : shelfBoxes) {
                    var moved = box.move(at).deflate(0.006);
                    helper.assertTrue(!moved.contains(px, py, pz),
                        "the held book is in the shelf when the hand is sent to " + java.util.Arrays.toString(g));
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void thingsMovingSidewaysDoNotGoThroughTheShelfPost(GameTestHelper helper) {
        BlockPos at = shelfNear(helper);
        var shapes = new dev.lumaria.handson.api.ObjectShape[] {dev.lumaria.handson.api.ObjectShape.book(1),
            dev.lumaria.handson.api.ObjectShape.book(0), dev.lumaria.handson.api.ObjectShape.DISC,
            dev.lumaria.handson.api.ObjectShape.SMALL, dev.lumaria.handson.api.ObjectShape.BLOCK};
        String[] names = {"book", "short book", "disc", "small", "block"};
        for (int k = 0; k < shapes.length; k++) {
            for (double speed : new double[] {0.05, 0.1, 0.3}) {
                for (double side : new double[] {1, -1}) {
                    DiscBody body = shapes[k].makeBody();
                    body.position.set(at.getX() + 0.5 + side * 0.25, at.getY() + 0.64, at.getZ() + 0.19);
                    body.orientation.identity();
                    body.velocity.set(side * speed, 0, 0);
                    for (int tick = 0; tick < 12; tick++) {
                        body.step(PhysicsEntity.solidsOf(helper.getLevel()), DiscBody.GRAVITY, java.util.List.of());
                    }
                    helper.assertTrue(Math.abs(body.position.x - at.getX() - 0.5) < 0.45,
                        names[k] + " at " + speed + " went through the post to " + (body.position.x - at.getX()));
                }
            }
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 900)
    public static void aTapOnABookInARecessDoesNotSendItOutOfTheShelf(GameTestHelper helper) {
        BlockPos at = shelfNear(helper);
        var level = helper.getLevel();
        double[] speeds = {0.05, 0.1};
        // Directions the hand can move through the book: into the recess, sideways, down on top of it, and up-and-in.
        double[][] ways = {{0, 0, 1}, {1, 0, 0}, {-1, 0, 0}, {0, -1, 0}, {0, 0.5, 1}, {0.7, 0, 0.7}};
        String[] names = {"into", "right", "left", "down", "up-and-in", "diagonal"};
        int total = speeds.length * ways.length;
        Vec3 rest = new Vec3(at.getX() + 0.5, at.getY() + 0.64, at.getZ() + 0.19);
        PlacedItem[] books = new PlacedItem[total];
        for (int n = 0; n < total; n++) {
            final int scenario = n;
            long start = n * 45L;
            double speed = speeds[n / ways.length];
            double[] way = ways[n % ways.length];
            helper.runAfterDelay(start, () -> {
                books[scenario] = spawn(helper);
                books[scenario].setItem(new ItemStack(Items.BOOK));
                books[scenario].setBookType(1);
                // Resting on the middle board, in the middle of the top recess, standing.
                books[scenario].setPos(rest.x, rest.y, rest.z);
            });
            Vector3d dir = new Vector3d(way[0], way[1], way[2]).normalize();
            for (int tick = 0; tick < 9; tick++) {
                final int t = tick;
                // The hand comes at it from outside it, moving the way it moves, until it has pushed it a little.
                helper.runAfterDelay(start + 15 + t, () -> books[scenario].touch(new DiscBody.Ball(
                    new Vector3d(rest.x, rest.y, rest.z).fma(Math.min(-0.25 + t * speed, -0.03), dir), 0.06, new Vector3d(dir).mul(speed))));
            }
            helper.runAfterDelay(start + 40, () -> {
                PlacedItem book = books[scenario];
                String what = names[scenario % ways.length] + " at " + speed;
                helper.assertTrue(!book.isRemoved(), what + ": the book is gone");
                double depth = dev.lumaria.handson.Sockets.depthInShelf(level, book.position());
                helper.assertTrue(depth > 0, what + ": the book left the recess, now at "
                    + book.position().subtract(at.getX(), at.getY(), at.getZ()));
                book.discard();
            });
        }
        helper.runAfterDelay(total * 45L + 20, helper::succeed);
    }

    @GameTest(template = "empty")
    public static void aCrouchingPlayerHasTheUsualStepHeightSoItStopsAtEdges(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        var attribute = player.getAttribute(net.minecraft.world.entity.ai.attributes.Attributes.STEP_HEIGHT);
        attribute.setBaseValue(1.1);
        player.setShiftKeyDown(false);
        helper.assertTrue(player.maxUpStep() > 1.0f, "a raised step height is lost when walking: " + player.maxUpStep());
        player.setShiftKeyDown(true);
        helper.assertTrue(player.maxUpStep() <= 0.6f + 1e-6f, "a crouching player can still step " + player.maxUpStep());
        attribute.setBaseValue(0.6);
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void anObjectOpenedOverARadialSlotGoesBackIntoThatSlot(GameTestHelper helper) {
        try {
            ServerPlayer player = mirrored(helper, new ItemStack(Items.IRON_PICKAXE));
            PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
            helper.assertTrue(held != null && !player.getMainHandItem().isEmpty(), "not held with the real item");
            int selected = player.getInventory().selected;
            int slot = (selected + 3) % 9;
            new Grip(false, Grip.INTO_SLOT - slot).apply(player);
            helper.assertTrue(player.getInventory().getItem(slot).is(Items.IRON_PICKAXE), "not in slot " + slot);
            helper.assertTrue(player.getMainHandItem().isEmpty(), "the hand kept the real item");
            helper.assertTrue(held.isRemoved(), "the object is still there");
            int count = 0;
            for (int i = 0; i < 36; i++) if (player.getInventory().getItem(i).is(Items.IRON_PICKAXE)) count++;
            helper.assertTrue(count == 1, "there are " + count + " pickaxes");
            helper.succeed();
        } finally {
            PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
        }
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void anObjectDespawnsLikeADropUnlessItIsDecoration(GameTestHelper helper) {
        PlacedItem plain = spawn(helper), deco = spawn(helper);
        plain.setLifeLimit(30);
        deco.setLifeLimit(30);
        plain.setItem(new ItemStack(Items.STICK));
        deco.setItem(new ItemStack(Items.STICK));
        plain.setPos(plain.getX() - 0.5, plain.getY(), plain.getZ());
        deco.setDeco(true);
        helper.runAfterDelay(60, () -> {
            helper.assertTrue(plain.isRemoved(), "an ordinary object did not despawn");
            helper.assertTrue(!deco.isRemoved(), "a decoration despawned");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void anObjectFromBeforeDespawnWasAddedIsKeptAndTheMenuChoicesWork(GameTestHelper helper) {
        PlacedItem old = spawn(helper);
        net.minecraft.nbt.CompoundTag tag = new net.minecraft.nbt.CompoundTag();
        tag.put("Item", new ItemStack(Items.STICK).save(helper.getLevel().registryAccess()));
        old.load(tag);
        helper.assertTrue(old.isDeco(), "an object saved before despawning existed is not kept");
        ServerPlayer player = player(helper, false);
        PlacedItem mine = spawn(helper);
        mine.setItem(new ItemStack(Items.STICK));
        helper.assertTrue(!mine.isDeco(), "a new object starts as decoration");
        new dev.lumaria.handson.Choice(mine.getId(), dev.lumaria.handson.Choice.TOGGLE_DECO).apply(player);
        helper.assertTrue(mine.isDeco(), "the menu did not mark it as decoration");
        new dev.lumaria.handson.Choice(mine.getId(), dev.lumaria.handson.Choice.TOGGLE_DECO).apply(player);
        helper.assertTrue(!mine.isDeco(), "the menu did not clear it");
        new dev.lumaria.handson.Choice(mine.getId(), dev.lumaria.handson.Choice.PICK_UP).apply(player);
        helper.assertTrue(mine.isRemoved() && player.getInventory().contains(new ItemStack(Items.STICK)), "the menu did not pick it up");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 120)
    public static void aFrozenObjectStaysWhereItIsAndGrabbingItFreesIt(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem frozen = spawn(helper);
        frozen.setItem(new ItemStack(Items.STICK));
        frozen.setPos(frozen.getX(), frozen.getY() + 1.5, frozen.getZ());
        new dev.lumaria.handson.Choice(frozen.getId(), dev.lumaria.handson.Choice.FREEZE).apply(player);
        helper.assertTrue(frozen.isFrozen() && frozen.isDeco(), "freezing did not freeze it, and keep it");
        double y = frozen.getY();
        helper.runAfterDelay(40, () -> {
            helper.assertTrue(Math.abs(frozen.getY() - y) < 1e-6, "a frozen object fell");
            // A hand bumping it does not move it either.
            frozen.touch(new DiscBody.Ball(new Vector3d(frozen.getX() - 0.1, frozen.getY(), frozen.getZ()), 0.06, new Vector3d(0.3, 0, 0)));
        });
        helper.runAfterDelay(60, () -> {
            helper.assertTrue(Math.abs(frozen.getY() - y) < 1e-6 && Math.abs(frozen.getX() - frozen.xo) < 1e-3, "a frozen object was knocked");
            Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
            frozen.setPos(hand.x, hand.y, hand.z);
            new Grip(false, frozen.getId()).apply(player);
            helper.assertTrue(!frozen.isFrozen() && frozen.isHeldBy(player, InteractionHand.MAIN_HAND), "grabbing did not free it");
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void decorationHasLimitsSoItCannotOutlastADeath(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        // Loot from a death cannot be kept.
        PlacedItem loot = spawn(helper);
        loot.setItem(new ItemStack(Items.IRON_SWORD));
        loot.setNoDeco(true);
        new dev.lumaria.handson.Choice(loot.getId(), dev.lumaria.handson.Choice.TOGGLE_DECO).apply(player);
        helper.assertTrue(!loot.isDeco(), "loot from a death was kept");
        new dev.lumaria.handson.Choice(loot.getId(), dev.lumaria.handson.Choice.FREEZE).apply(player);
        helper.assertTrue(!loot.isFrozen(), "loot from a death was frozen");
        // Only so many.
        int before = dev.lumaria.handson.HandsConfig.maxDecoPerPlayer;
        dev.lumaria.handson.HandsConfig.maxDecoPerPlayer = 2;
        try {
            for (int i = 0; i < 3; i++) {
                PlacedItem stick = spawn(helper);
                stick.setItem(new ItemStack(Items.STICK));
                stick.setPos(stick.getX() + 0.3 * i, stick.getY(), stick.getZ());
                new dev.lumaria.handson.Choice(stick.getId(), dev.lumaria.handson.Choice.TOGGLE_DECO).apply(player);
                helper.assertTrue(stick.isDeco() == (i < 2), "stick " + i + (stick.isDeco() ? " was kept past the limit" : " was refused under the limit"));
            }
        } finally {
            dev.lumaria.handson.HandsConfig.maxDecoPerPlayer = before;
        }
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void droppedOverATakenSlotSwapsInsteadOfLosingAnything(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.getInventory().setItem(3, new ItemStack(Items.STICK));
        PlacedItem disc = spawn(helper);
        disc.stowInto(player, 3, InteractionHand.MAIN_HAND);
        helper.assertTrue(disc.isRemoved(), "it stayed");
        helper.assertTrue(player.getInventory().getItem(3).is(Items.MUSIC_DISC_CAT), "the slot did not get the dropped item");
        boolean stickFound = player.getInventory().countItem(Items.STICK) == 1;
        for (PlacedItem found : helper.getLevel().getEntitiesOfClass(PlacedItem.class, new net.minecraft.world.phys.AABB(player.blockPosition()).inflate(6))) {
            if (found.getItem().is(Items.STICK)) stickFound = true;
        }
        helper.assertTrue(stickFound, "the old item was lost");
        // An empty slot takes it with nothing coming out; the first inventory slot works too.
        PlacedItem again = spawn(helper);
        again.stowInto(player, 9, InteractionHand.MAIN_HAND);
        helper.assertTrue(player.getInventory().getItem(9).is(Items.MUSIC_DISC_CAT), "inventory slot not used");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void aBookRestingInARecessCountsTowardsTheShelfSignal(GameTestHelper helper) {
        BlockPos at = shelfNear(helper);
        var level = helper.getLevel();
        var state = level.getBlockState(at);
        helper.assertTrue(state.getAnalogOutputSignal(level, at) == 0, "an empty shelf gives a signal");
        // Two books let down into the top recess: they fall onto the middle board and lie there.
        PlacedItem[] books = new PlacedItem[2];
        for (int i = 0; i < 2; i++) {
            books[i] = spawn(helper);
            books[i].setItem(new ItemStack(Items.BOOK));
            books[i].setPos(at.getX() + 0.3 + 0.4 * i, at.getY() + 0.8, at.getZ() + 0.19);
        }
        helper.runAfterDelay(120, () -> {
            for (PlacedItem book : books) {
                helper.assertTrue(!book.isRemoved(), "a book vanished");
                helper.assertTrue(book.getY() > at.getY() + 0.55 && book.getY() < at.getY() + 0.75, "the book is not on the board: " + (book.getY() - at.getY()));
                helper.assertTrue(book.isAsleep(), "the book is not at rest");
            }
            helper.assertTrue(dev.lumaria.handson.Sockets.restingBooks(level, at) == 2, "not two resting: " + dev.lumaria.handson.Sockets.restingBooks(level, at));
            helper.assertTrue(level.getBlockState(at).getAnalogOutputSignal(level, at) == 2, "the signal is not 2: " + level.getBlockState(at).getAnalogOutputSignal(level, at));
            // A book taken away takes its count with it.
            books[0].discard();
            helper.runAfterDelay(2, () -> {
                helper.assertTrue(level.getBlockState(at).getAnalogOutputSignal(level, at) == 1, "the signal did not drop");
                helper.succeed();
            });
        });
    }

    private static void letGoAt(ServerPlayer player, PlacedItem placed, Vec3 where) {
        Vec3 hand = Hands.position(player, InteractionHand.MAIN_HAND);
        placed.setPos(hand.x, hand.y, hand.z);
        new Grip(false, placed.getId()).apply(player);
        new Grip(false, Grip.LET_GO, new Vector3f(), new Vector3f(), Optional.of(where), new Quaternionf()).apply(player);
    }

    private static void handOver(ServerPlayer player, Vec3 point) {
        player.moveTo(point.x, point.y + 0.3 - player.getEyeHeight(), point.z - 0.6, 0f, 0f);
    }

    @GameTest(template = "empty")
    public static void aLecternTakesABookAndGivesItBack(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        BlockPos at = helper.absolutePos(new BlockPos(3, 2, 3));
        helper.getLevel().setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.LECTERN.defaultBlockState());
        PlacedItem book = spawn(helper);
        book.setItem(new ItemStack(Items.WRITABLE_BOOK));
        letGoAt(player, book, new Vec3(at.getX() + 0.5, at.getY() + 1.1, at.getZ() + 0.5));
        helper.assertTrue(helper.getLevel().getBlockState(at).getValue(net.minecraft.world.level.block.LecternBlock.HAS_BOOK),
            "the lectern did not take the book");
        helper.assertTrue(book.isRemoved(), "the object is still there");
        handOver(player, new Vec3(at.getX() + 0.5, at.getY() + 1.1, at.getZ() + 0.5));
        new Grip(false, Grip.FROM_TOP).apply(player);
        PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        helper.assertTrue(held instanceof PlacedItem object && object.getItem().is(Items.WRITABLE_BOOK), "no book taken");
        helper.assertTrue(!helper.getLevel().getBlockState(at).getValue(net.minecraft.world.level.block.LecternBlock.HAS_BOOK),
            "the lectern still has a book");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aLecternTakesOnlyBooks(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        BlockPos at = helper.absolutePos(new BlockPos(3, 2, 3));
        helper.getLevel().setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.LECTERN.defaultBlockState());
        PlacedItem sword = spawn(helper);
        sword.setItem(new ItemStack(Items.IRON_SWORD));
        letGoAt(player, sword, new Vec3(at.getX() + 0.5, at.getY() + 1.1, at.getZ() + 0.5));
        helper.assertTrue(!helper.getLevel().getBlockState(at).getValue(net.minecraft.world.level.block.LecternBlock.HAS_BOOK)
            && !sword.isRemoved(), "a sword went on a lectern");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void aDecoratedPotTakesAndGivesOneAtATime(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        BlockPos at = helper.absolutePos(new BlockPos(3, 2, 3));
        helper.getLevel().setBlockAndUpdate(at, net.minecraft.world.level.block.Blocks.DECORATED_POT.defaultBlockState());
        Vec3 over = new Vec3(at.getX() + 0.5, at.getY() + 1.1, at.getZ() + 0.5);
        for (int i = 0; i < 2; i++) {
            PlacedItem apple = spawn(helper);
            apple.setItem(new ItemStack(Items.APPLE));
            letGoAt(player, apple, over);
            helper.assertTrue(apple.isRemoved(), "the pot did not take apple " + (i + 1));
            new Grip(false, Grip.LET_GO).apply(player);
        }
        var pot = (net.minecraft.world.level.block.entity.DecoratedPotBlockEntity) helper.getLevel().getBlockEntity(at);
        helper.assertTrue(pot.getTheItem().is(Items.APPLE) && pot.getTheItem().getCount() == 2, "not two apples inside");
        handOver(player, over);
        new Grip(false, Grip.FROM_TOP).apply(player);
        PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
        helper.assertTrue(held instanceof PlacedItem object && object.getItem().is(Items.APPLE), "no apple taken");
        helper.assertTrue(pot.getTheItem().getCount() == 1, "the pot did not keep one");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void booksAreBoxesTheSizeOfAShelfBook(GameTestHelper helper) {
        var shape = dev.lumaria.handson.api.ObjectShape.of(new ItemStack(Items.ENCHANTED_BOOK));
        helper.assertTrue(shape.kind() == dev.lumaria.handson.api.ObjectShape.Kind.BOOK, "a book is not a book: " + shape.kind());
        helper.assertTrue(Math.abs(shape.halfWidth() - 0.125 * 0.65) < 1e-6 && Math.abs(shape.halfHeight() - 0.1875 * 0.65) < 1e-6
            && Math.abs(shape.halfThick() - 0.1875 * 0.65) < 1e-6, "not the size of a book object");
        helper.assertTrue(shape.makeBody().boxy, "not a box");
        PlacedItem placed = spawn(helper);
        placed.setItem(new ItemStack(Items.BOOK));
        placed.setVisorSize(0.3f);
        helper.assertTrue(Math.abs(placed.shape().size() - 0.65f) < 1e-6, "the hand's size changed a book");
        helper.succeed();
    }

    @GameTest(template = "empty")
    public static void theOtherHandGetsTheRealItemToo(GameTestHelper helper) {
        try {
            ServerPlayer player = player(helper, false);
            PhysicsEntity.MIRROR_TEST_PLAYERS.add(player.getUUID());
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.IRON_HOE));
            new Grip(true, Grip.TAKE_OUT).apply(player);
            PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.OFF_HAND);
            helper.assertTrue(held != null && held.isMirrored(), "not mirrored in the other hand");
            helper.assertTrue(player.getOffhandItem().is(Items.IRON_HOE), "the real item is not in the other hand");
            helper.assertTrue(player.getMainHandItem().isEmpty(), "it went to the wrong hand");
            new Grip(true, Grip.LET_GO).apply(player);
            helper.assertTrue(player.getOffhandItem().isEmpty(), "the other hand kept the item");
            helper.assertTrue(held instanceof PlacedItem free && free.getItem().is(Items.IRON_HOE), "it did not come back");
            helper.succeed();
        } finally {
            PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
        }
    }

    @GameTest(template = "empty")
    public static void useOfTheRealItemCarriesOverToTheObject(GameTestHelper helper) {
        try {
            ServerPlayer player = mirrored(helper, new ItemStack(Items.DIAMOND_SWORD));
            PlacedItem held = (PlacedItem) PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
            // Hitting things wears it down: the object follows.
            player.getMainHandItem().setDamageValue(40);
            helper.runAfterDelay(3, () -> {
                helper.assertTrue(held.getItem().getDamageValue() == 40, "the object did not follow the wear: " + held.getItem().getDamageValue());
                // Eaten or placed: used up, and the object goes with it.
                player.getInventory().setItem(player.getInventory().selected, ItemStack.EMPTY);
                helper.runAfterDelay(3, () -> {
                    helper.assertTrue(held.isRemoved(), "the object stayed after the item was used up");
                    helper.assertTrue(player.getMainHandItem().isEmpty(), "an item appeared");
                    PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
                    helper.succeed();
                });
            });
        } catch (RuntimeException e) {
            PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
            throw e;
        }
    }

    @GameTest(template = "empty")
    public static void nothingIsDuplicatedWhenItIsPutAwayOrLeftBehind(GameTestHelper helper) {
        try {
            ServerPlayer player = mirrored(helper, new ItemStack(Items.IRON_PICKAXE));
            PhysicsEntity held = PhysicsEntity.inHand(player, InteractionHand.MAIN_HAND);
            new Grip(false, Grip.PUT_AWAY).apply(player);
            int count = 0;
            for (ItemStack stack : player.getInventory().items) if (stack.is(Items.IRON_PICKAXE)) count++;
            helper.assertTrue(count == 1, "the pickaxe is in the inventory " + count + " times");
            helper.assertTrue(held.isRemoved(), "the object stayed");
            helper.assertTrue(player.getMainHandItem().isEmpty(), "still in the hand after being put away");
            // A player who is gone while holding: the item stays theirs and the object just goes.
            ServerPlayer other = mirrored(helper, new ItemStack(Items.IRON_AXE));
            PhysicsEntity theirs = PhysicsEntity.inHand(other, InteractionHand.MAIN_HAND);
            other.setHealth(0);
            helper.runAfterDelay(3, () -> {
                int axes = helper.getLevel().getEntitiesOfClass(PlacedItem.class, other.getBoundingBox().inflate(8),
                    found -> found.getItem().is(Items.IRON_AXE) && !found.isRemoved()).size();
                helper.assertTrue(axes == 0, "an object was left behind: " + axes);
                PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
                helper.succeed();
            });
        } catch (RuntimeException e) {
            PhysicsEntity.MIRROR_TEST_PLAYERS.clear();
            throw e;
        }
    }
}
