package dev.lumaria.handson.test;

import dev.lumaria.handson.Grip;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.PlacedItem;
import java.util.List;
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
        ItemEntity dirt = player.drop(new ItemStack(Items.DIRT), true);
        helper.assertTrue(disc != null && dirt != null, "a normal drop was taken over");
        helper.assertEntityNotPresent(HandsOn.PLACED_ITEM.get());
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void fallsRestsAndFallsAgain(GameTestHelper helper) {
        PlacedItem placed = spawn(helper);
        double floorTop = helper.absolutePos(new BlockPos(2, 2, 2)).getY();
        helper.runAtTickTime(40, () -> {
            helper.assertTrue(Math.abs(placed.getY() - floorTop) < 0.01, "not resting on the floor: " + (placed.getY() - floorTop));
            helper.setBlock(new BlockPos(2, 1, 2), Blocks.AIR);
        });
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(placed.getY() < floorTop - 0.5, "did not fall when the block went");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 6200)
    public static void doesNotDespawn(GameTestHelper helper) {
        PlacedItem placed = spawn(helper);
        // Ordinary drops vanish after 6000 ticks.
        helper.runAtTickTime(6100, () -> {
            helper.assertTrue(!placed.isRemoved(), "it despawned");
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
        placed.interact(player, InteractionHand.MAIN_HAND);
        placed.interact(player, InteractionHand.MAIN_HAND);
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
        helper.assertTrue(player.getMainHandItem().isEmpty(), "appeared in the hand at once");
        helper.succeedWhen(() -> {
            helper.assertTrue(player.getMainHandItem().is(Items.MUSIC_DISC_CAT) && placed.isRemoved(), "never arrived");
        });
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
    public static void thrownItemTravelsBouncesAndStops(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.MUSIC_DISC_CAT));
        new Grip(false, Grip.LET_GO, new org.joml.Vector3f(0.15f, 0.25f, 0f),
            new org.joml.Vector3f()).apply(player);
        helper.assertTrue(player.getMainHandItem().isEmpty(), "still held");
        List<PlacedItem> thrown = helper.getLevel().getEntitiesOfClass(PlacedItem.class, player.getBoundingBox().inflate(4));
        helper.assertTrue(thrown.size() == 1, "nothing was thrown");
        PlacedItem placed = thrown.get(0);
        double startX = placed.getX();
        boolean[] bounced = {false};
        double[] lastY = {0};
        helper.onEachTick(() -> {
            double y = placed.getDeltaMovement().y;
            if (lastY[0] < -0.15 && y > 0) bounced[0] = true;
            lastY[0] = y;
        });
        helper.runAtTickTime(100, () -> {
            helper.assertTrue(placed.getX() - startX > 0.7, "went only " + (placed.getX() - startX));
            helper.assertTrue(bounced[0], "did not bounce");
            helper.assertTrue(placed.onGround() && !placed.isAirborne() && placed.getDeltaMovement().horizontalDistance() < 0.01,
                "still moving");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void slidesOffAnEdgeInsteadOfFloating(GameTestHelper helper) {
        floor(helper);
        helper.setBlock(new BlockPos(2, 2, 2), Blocks.STONE);
        // Just past the block's side: its box still catches the top, its middle does not.
        PlacedItem placed = helper.spawn(HandsOn.PLACED_ITEM.get(), new Vec3(3.1, 3.2, 2.5));
        placed.setItem(new ItemStack(Items.MUSIC_DISC_CAT));
        double floorTop = helper.absolutePos(new BlockPos(2, 2, 2)).getY();
        helper.runAtTickTime(60, () -> {
            helper.assertTrue(Math.abs(placed.getY() - floorTop) < 0.01, "still up there: " + (placed.getY() - floorTop));
            helper.succeed();
        });
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void landsFlatAfterTumbling(GameTestHelper helper) {
        PlacedItem placed = spawn(helper);
        placed.setTumble(new org.joml.Quaternionf().rotationXYZ(0.3f, 1.1f, 0.2f), new org.joml.Vector3f(0.5f, 0.1f, 0.3f));
        helper.runAtTickTime(60, () -> {
            org.joml.Vector3f face = placed.getOrientation().transform(new org.joml.Vector3f(0, 0, 1));
            helper.assertTrue(Math.abs(face.y) > 0.99f, "not lying flat: " + face.y);
            helper.succeed();
        });
    }

    @GameTest(template = "empty")
    public static void gripRefusesWhatItShould(GameTestHelper helper) {
        ServerPlayer player = player(helper, false);
        PlacedItem placed = spawn(helper);
        player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.DIRT));
        new Grip(false, placed.getId()).apply(player);
        new Grip(false, Grip.LET_GO).apply(player);
        helper.assertTrue(!placed.isRemoved(), "grabbed with a full hand");
        helper.assertTrue(player.getMainHandItem().is(Items.DIRT), "let go of an ordinary item");
        helper.succeed();
    }
}
