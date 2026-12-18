package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.lumaria.handson.Grip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.player.pose.PlayerPoseType;
import org.vmstudio.visor.api.common.HandType;

/**
 * The hotbar as a place, not a list: click the right stick and Visor's own grip menu picture (its 3 by 3 grid of slots, from
 * Visor's files) opens just in front of your right hand and stays where it opened. The grid is laid out as Visor lays it out:
 * the centre and top-left places are the two hands' slots, so they are empty here, and the other seven are the middle
 * hotbar slots. Reach in and grip to take an item out as a physical object; let go of an object over a slot to put it back.
 * The centre place is kept for quick actions. Click the stick again to close it.
 */
final class Radial {
    private Radial() {}

    /**
     * Visor's grip menu pictures (in Visor's own jar), one for each place with that place lit: the centre, then clockwise
     * from the top.
     */
    private static final ResourceLocation[] PICTURE = new ResourceLocation[9];
    static {
        String[] names = {"default", "top", "top_right", "right", "bottom_right", "bottom", "bottom_left", "left", "top_left"};
        for (int i = 0; i < 9; i++) {
            PICTURE[i] = ResourceLocation.fromNamespaceAndPath("visor", "textures/gui/overlays/hotbar/" + names[i] + ".png");
        }
    }
    /** The picture is 98 pixels square; a slot is the middle of its cell. Where each place's middle is, in pixels. */
    private static final int[][] CELL = {{49, 49}, {49, 13}, {85, 13}, {85, 49}, {85, 85}, {49, 85}, {13, 85}, {13, 49}, {13, 13}};
    private static final int PICTURE_SIZE = 98;
    /**
     * The inventory slot each place of the grid shows, or -1 for none. The centre is kept for quick actions. Places run
     * clockwise from the top: the seven middle hotbar slots, then (top left) the first slot of the inventory above the hotbar.
     * The hands' own slots, the first and last of the hotbar, are not shown.
     */
    private static final int[] SLOT_OF = {-1, 1, 2, 3, 4, 5, 6, 7, 9};
    /** The hands: the left is the first slot, the right the last. */
    static final int LEFT_HAND = 0, RIGHT_HAND = 8;
    /** Metres to a pixel of the picture. */
    private static final float PIXEL = 0.0034f;
    /** How near a hand has to be to a slot to be in it. */
    private static final double REACH = 0.065;

    private static final Grid RIGHT = new Grid(HandType.MAIN), LEFT = new Grid(HandType.OFFHAND);

    static boolean isOpen() {
        return RIGHT.open || LEFT.open;
    }

    /** A stick was clicked: that hand's grid opens in front of it (or closes). The two never open together. */
    static void clicked(HandType hand) {
        Grid grid = hand == HandType.MAIN ? RIGHT : LEFT;
        Grid other = grid == RIGHT ? LEFT : RIGHT;
        if (!grid.open) other.open = false;
        grid.clicked();
    }

    /** The inventory slot whose place this point is in, on whichever grid is open, or -1. */
    static int slotNear(Vec3 hand) {
        int slot = RIGHT.slotNear(hand);
        return slot >= 0 ? slot : LEFT.slotNear(hand);
    }

    static void tick(LocalPlayer player) {
        RIGHT.tick(player);
        LEFT.tick(player);
    }

    static void render(RenderLevelStageEvent event) {
        RIGHT.render(event);
        LEFT.render(event);
    }

    /** One grid of slots, opened at one hand. */
    static final class Grid {
    private final HandType owner;
    boolean open;
    private Vec3 centre = Vec3.ZERO;
    private final Vector3f ACROSS = new Vector3f(), UP = new Vector3f(), NORMAL = new Vector3f();
    private int hoverMain = -1, hoverOff = -1;

    Grid(HandType owner) {
        this.owner = owner;
    }

    /** The stick was clicked: open the grid in front of this hand, or close it. */
    void clicked() {
        if (open) {
            open = false;
            return;
        }
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null) return;
        var poses = local.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return;
        Vec3 head = poses.getHmd().getPositionVec3();
        Vec3 hand = poses.getHand(owner).getPositionVec3().add(HandCollision.offset(owner));
        Vec3 pointing = poses.getHand(owner).getDirectionVec3();
        if (pointing.lengthSqr() < 1.0e-4) pointing = hand.subtract(head);
        pointing = pointing.normalize();
        // Just beyond the right hand, along the way the hand points, and square to that angle (so tilting the hand tilts it),
        // where it stays. If that would turn it away from you, it faces the head instead.
        centre = hand.add(pointing.scale(0.2));
        Vec3 toHead = head.subtract(centre).normalize();
        Vec3 facing = pointing.reverse();
        // It may lean up (hand pointing down) but never down (hand pointing up): then it stands upright, which is easy to reach.
        if (facing.y < 0) facing = new Vec3(facing.x, 0, facing.z);
        if (facing.lengthSqr() < 0.01) facing = toHead;
        facing = facing.normalize();
        if (facing.dot(toHead) < 0.2) facing = toHead;
        NORMAL.set((float) facing.x, (float) facing.y, (float) facing.z).normalize();
        ACROSS.set(0, 1, 0).cross(NORMAL);
        if (ACROSS.lengthSquared() < 0.01f) ACROSS.set((float) toHead.z, 0, (float) -toHead.x);
        ACROSS.normalize();
        UP.set(NORMAL).cross(ACROSS).normalize();
        open = true;
        Radial.buzz(HandType.MAIN, 1200);
        Radial.buzz(HandType.OFFHAND, 1200);
    }

    /** A place of the grid, in the world. */
    private Vec3 place(int index) {
        float x = (CELL[index][0] - PICTURE_SIZE / 2f) * PIXEL, y = -(CELL[index][1] - PICTURE_SIZE / 2f) * PIXEL;
        return centre.add(ACROSS.x * x + UP.x * y, ACROSS.y * x + UP.y * y, ACROSS.z * x + UP.z * y);
    }

    /** The inventory slot whose place on the grid this point is in, or -1. */
    int slotNear(Vec3 hand) {
        if (!open) return -1;
        for (int index = 0; index < 9; index++) {
            if (SLOT_OF[index] >= 0 && place(index).distanceTo(hand) <= REACH) return SLOT_OF[index];
        }
        return -1;
    }


    /** Called every client tick while open: close it if you have walked off, and buzz as a hand goes into a slot. */
    void tick(LocalPlayer player) {
        if (!open) return;
        if (player.position().distanceToSqr(centre.x, player.getY(), centre.z) > 4 * 4) {
            open = false;
            return;
        }
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return;
        int main = slotNear(local.getPoseData().getHand(HandType.MAIN).getPositionVec3().add(HandCollision.offset(HandType.MAIN)));
        int off = slotNear(local.getPoseData().getHand(HandType.OFFHAND).getPositionVec3().add(HandCollision.offset(HandType.OFFHAND)));
        if (main != hoverMain && main >= 0) Radial.buzz(HandType.MAIN, 500);
        if (off != hoverOff && off >= 0) Radial.buzz(HandType.OFFHAND, 500);
        hoverMain = main;
        hoverOff = off;
        tap(player, HandType.MAIN, main);
        tap(player, HandType.OFFHAND, off);
    }

    private final boolean[] poked = new boolean[2];
    private final long[] lastTap = {-100, -100};

    /**
     * A tap: a hand that is holding an object pushes it into a taken slot (through the picture, towards where it faces)
     * and the two swap: the object goes in, what was there comes out into the same hand.
     */
    private void tap(LocalPlayer player, HandType type, int slot) {
        int side = type == HandType.MAIN ? 0 : 1;
        var local = VisorAPI.client().getVRLocalPlayer();
        InteractionHand mcHand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        if (slot < 0 || local == null || local.getPoseData() == null
            || dev.lumaria.handson.api.PhysicsEntity.inHand(player, mcHand) == null || player.getInventory().getItem(slot).isEmpty()) {
            poked[side] = false;
            return;
        }
        Vec3 hand = local.getPoseData().getHand(type).getPositionVec3().add(HandCollision.offset(type));
        Vec3 from = place(placeOf(slot));
        double depth = (hand.x - from.x) * NORMAL.x + (hand.y - from.y) * NORMAL.y + (hand.z - from.z) * NORMAL.z;
        long now = player.level().getGameTime();
        if (depth < -0.025 && !poked[side] && now - lastTap[side] > 20) {
            poked[side] = true;
            lastTap[side] = now;
            Radial.buzz(type, 2500);
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(Radial.putBack(type == HandType.OFFHAND, slot));
        } else if (depth > -0.01) {
            poked[side] = false;
        }
    }


    /** Draw the grid, where it opened, turned to face the head. */
    void render(RenderLevelStageEvent event) {
        if (!open || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var game = Minecraft.getInstance();
        var player = game.player;
        if (player == null) return;
        PoseStack pose = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        var buffers = game.renderBuffers().bufferSource();
        Quaternionf face = new Quaternionf().setFromNormalized(new Matrix3f(ACROSS, UP, NORMAL));
        int light = LightTexture.pack(15, 15);
        // Visor's picture, with the place a hand is in lit (the main hand's, else the off hand's).
        int lit = placeOf(hoverMain >= 0 ? hoverMain : hoverOff);
        // A type with no shading from the way it faces, so it is never dark however it is turned.
        RenderType type = RenderType.text(PICTURE[lit]);
        Radial.quad(buffers.getBuffer(type), pose, centre.subtract(camera), ACROSS, UP, NORMAL, PICTURE_SIZE / 2f * PIXEL, 255, 255, 255, 255, light);
        buffers.endBatch(type);
        // The world's things are still waiting to be drawn (the game draws them after this stage): draw them now, in the
        // world's lighting, or they would be drawn in the menu's lighting below, and come out darker, lit from underneath.
        buffers.endBatch();
        // The menu's lights point the way they do on a screen, which in the world is some fixed direction, so an item on a
        // grid facing another way is lit wrongly. Light it from the grid's own front instead (a little above and to each
        // side), whichever way the grid faces: the front faces are bright and nothing is lit from behind.
        com.mojang.blaze3d.systems.RenderSystem.setShaderLights(
            new Vector3f(NORMAL).add(new Vector3f(UP).mul(0.35f)).add(new Vector3f(ACROSS).mul(0.25f)).normalize(),
            new Vector3f(NORMAL).add(new Vector3f(UP).mul(0.35f)).sub(new Vector3f(ACROSS).mul(0.25f)).normalize());
        for (int index = 0; index < 9; index++) {
            int slot = SLOT_OF[index];
            if (slot < 0) continue;
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.isEmpty()) continue;
            boolean hovered = slot == hoverMain || slot == hoverOff;
            Vec3 at = place(index).add(NORMAL.x * 0.012, NORMAL.y * 0.012, NORMAL.z * 0.012).subtract(camera);
            float size = 16 * PIXEL * (hovered ? 1.25f : 1f);
            pose.pushPose();
            pose.translate(at.x, at.y, at.z);
            pose.mulPose(face);
            pose.scale(size, size, size);
            game.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, light, OverlayTexture.NO_OVERLAY, pose, buffers,
                game.level, 0);
            pose.popPose();
        }
        buffers.endBatch();
        // Back to the world's lighting for whatever is drawn after.
        if (game.level != null && game.level.effects().constantAmbientLight()) com.mojang.blaze3d.platform.Lighting.setupNetherLevel();
        else com.mojang.blaze3d.platform.Lighting.setupLevel();
        // The name of the item a hand is over, under the grid as Visor puts it.
        if (SLOT_OF[lit] >= 0) {
            ItemStack stack = player.getInventory().getItem(SLOT_OF[lit]);
            if (!stack.isEmpty()) {
                // In the item's rarity colour, and in italics if it has been named, as Visor does.
                var name = net.minecraft.network.chat.Component.empty().append(stack.getHoverName()).withStyle(stack.getRarity().color());
                if (stack.has(net.minecraft.core.component.DataComponents.CUSTOM_NAME)) name.withStyle(net.minecraft.ChatFormatting.ITALIC);
                Vec3 under = centre.subtract(camera).add(UP.x * -(PICTURE_SIZE / 2f + 8) * PIXEL, UP.y * -(PICTURE_SIZE / 2f + 8) * PIXEL,
                    UP.z * -(PICTURE_SIZE / 2f + 8) * PIXEL);
                pose.pushPose();
                pose.translate(under.x, under.y, under.z);
                pose.mulPose(face);
                float text = PIXEL * 1.1f;
                pose.scale(text, -text, text);
                game.font.drawInBatch(name, -game.font.width(name) / 2f, -4, 0xFFFFFFFF, false, pose.last().pose(), buffers,
                    net.minecraft.client.gui.Font.DisplayMode.NORMAL, 0x80000000, light);
                pose.popPose();
                buffers.endBatch();
            }
        }
    }

    }

    /** Which place of the grid shows this inventory slot, or 0. */
    private static int placeOf(int slot) {
        for (int index = 0; index < 9; index++) if (SLOT_OF[index] == slot && slot >= 0) return index;
        return 0;
    }

    /** A free hand gripped in a slot that holds an item: take it out as a held object. True if it did. */
    static boolean takeOut(LocalPlayer player, HandType type, int slot) {
        var game = Minecraft.getInstance();
        int hand = type == HandType.MAIN ? RIGHT_HAND : LEFT_HAND;
        var inventory = player.getInventory();
        if (game.gameMode == null || slot < 0 || inventory.getItem(slot).isEmpty() || !inventory.getItem(hand).isEmpty()) return false;
        // One item goes to the hand's own slot, and from there is taken out as an object, as it is from a hand. A stack
        // keeps the rest where it was (taking the whole stack would leave the other items in the hand, to come out one by one).
        int container = player.inventoryMenu.containerId, from = slot < 9 ? 36 + slot : slot, to = 36 + hand;
        if (inventory.getItem(slot).getCount() == 1) {
            game.gameMode.handleInventoryMouseClick(container, from, hand, ClickType.SWAP, player);
        } else {
            game.gameMode.handleInventoryMouseClick(container, from, 0, ClickType.PICKUP, player);
            game.gameMode.handleInventoryMouseClick(container, to, 1, ClickType.PICKUP, player);
            game.gameMode.handleInventoryMouseClick(container, from, 0, ClickType.PICKUP, player);
        }
        buzz(type, 2500);
        return true;
    }

    /** Opening a hand over a slot: the object it holds goes back to that slot. */
    static Grip putBack(boolean offhand, int slot) {
        return new Grip(offhand, Grip.INTO_SLOT - slot);
    }

    static void buzz(HandType hand, int micros) {
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(hand, micros);
    }

    /** A square of the grid's picture, facing the head, centred at {@code at} (already relative to the camera). */
    private static void quad(VertexConsumer buffer, PoseStack pose, Vec3 at, Vector3f ACROSS, Vector3f UP, Vector3f NORMAL, float half, int r, int g, int b, int a, int light) {
        var last = pose.last();
        float[][] corner = {{-1, -1, 0, 1}, {1, -1, 1, 1}, {1, 1, 1, 0}, {-1, 1, 0, 0}};
        for (float[] c : corner) {
            float x = (float) at.x + (ACROSS.x * c[0] + UP.x * c[1]) * half;
            float y = (float) at.y + (ACROSS.y * c[0] + UP.y * c[1]) * half;
            float z = (float) at.z + (ACROSS.z * c[0] + UP.z * c[1]) * half;
            buffer.addVertex(last, x, y, z).setColor(r, g, b, a).setUv(c[2], c[3]).setLight(light);
        }
    }
}
