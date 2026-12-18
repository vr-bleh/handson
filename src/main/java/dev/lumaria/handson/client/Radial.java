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
 * The hotbar as a place, not a list: click the right stick and a ring of slots opens in front of you and stays where it
 * opened. Each slot holds an item of the hotbar's seven middle slots (the two end slots are your hands). Reach in and grip
 * to take an item out as a physical object; let go of an object in a slot to put it back. Four sectors (up, right, down,
 * left) are kept for quick actions. Click the stick again to close it.
 */
final class Radial {
    private Radial() {}

    private static final ResourceLocation RING = ResourceLocation.fromNamespaceAndPath("handson", "textures/gui/slot_ring.png");
    /** Eight places round the ring, clockwise from up: one kept for quick actions, then the seven middle hotbar slots. */
    private static final int SECTORS = 8;
    /** The hotbar slot (0 to 8) of each place, or -1 for the quick action place. The hands' own slots are not shown. */
    private static final int[] SLOT_OF = {-1, 1, 2, 3, 4, 5, 6, 7};
    /** The hands: the left is the first slot, the right the last. */
    static final int LEFT_HAND = 0, RIGHT_HAND = 8;
    private static final float RADIUS = 0.2f, SLOT = 0.055f;
    /** How near a hand has to be to a slot to be in it. */
    private static final double REACH = 0.085;

    private static boolean open;
    private static Vec3 centre = Vec3.ZERO;
    private static final Vector3f ACROSS = new Vector3f(), UP = new Vector3f(), NORMAL = new Vector3f();
    private static int hoverMain = -1, hoverOff = -1;

    static boolean isOpen() {
        return open;
    }

    /** The right stick was clicked: open the ring where you are looking, or close it. */
    static void clicked() {
        if (open) {
            open = false;
            return;
        }
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null) return;
        var poses = local.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return;
        Vec3 head = poses.getHmd().getPositionVec3();
        Vec3 look = poses.getHmd().getDirectionVec3();
        Vec3 ahead = new Vec3(look.x, 0, look.z);
        if (ahead.lengthSqr() < 1.0e-4) ahead = new Vec3(0, 0, 1);
        ahead = ahead.normalize();
        // In front of the chest, a little lower than the eyes, and turned to face the head, where it stays.
        centre = head.add(ahead.scale(0.6)).add(0, -0.35, 0);
        Vec3 back = head.subtract(centre);
        NORMAL.set((float) back.x, (float) back.y, (float) back.z).normalize();
        ACROSS.set(0, 1, 0).cross(NORMAL).normalize();
        UP.set(NORMAL).cross(ACROSS).normalize();
        open = true;
        buzz(HandType.MAIN, 1200);
        buzz(HandType.OFFHAND, 1200);
    }

    /** A place on the ring, in the world. */
    private static Vec3 place(int sector) {
        double angle = Math.toRadians(sector * (360.0 / SECTORS));
        float x = (float) Math.sin(angle) * RADIUS, y = (float) Math.cos(angle) * RADIUS;
        return centre.add(ACROSS.x * x + UP.x * y, ACROSS.y * x + UP.y * y, ACROSS.z * x + UP.z * y);
    }

    /** The hotbar slot whose place on the ring this point is in, or -1. */
    static int slotNear(Vec3 hand) {
        if (!open) return -1;
        for (int sector = 0; sector < SECTORS; sector++) {
            if (SLOT_OF[sector] >= 0 && place(sector).distanceTo(hand) <= REACH) return SLOT_OF[sector];
        }
        return -1;
    }

    /** Called every client tick while open: close it if you have walked off, and buzz as a hand goes into a slot. */
    static void tick(LocalPlayer player) {
        if (!open) return;
        if (player.position().distanceToSqr(centre.x, player.getY(), centre.z) > 4 * 4) {
            open = false;
            return;
        }
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return;
        int main = slotNear(local.getPoseData().getHand(HandType.MAIN).getPositionVec3().add(HandCollision.offset(HandType.MAIN)));
        int off = slotNear(local.getPoseData().getHand(HandType.OFFHAND).getPositionVec3().add(HandCollision.offset(HandType.OFFHAND)));
        if (main != hoverMain && main >= 0) buzz(HandType.MAIN, 500);
        if (off != hoverOff && off >= 0) buzz(HandType.OFFHAND, 500);
        hoverMain = main;
        hoverOff = off;
    }

    /** A free hand gripped in a slot that holds an item: take it out as a held object. True if it did. */
    static boolean takeOut(LocalPlayer player, HandType type, int slot) {
        var game = Minecraft.getInstance();
        int hand = type == HandType.MAIN ? RIGHT_HAND : LEFT_HAND;
        var inventory = player.getInventory();
        if (game.gameMode == null || slot < 0 || inventory.getItem(slot).isEmpty() || !inventory.getItem(hand).isEmpty()) return false;
        // The item goes to the hand's own slot, and from there is taken out as an object, as it is from a hand.
        game.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, 36 + slot, hand, ClickType.SWAP, player);
        buzz(type, 2500);
        return true;
    }

    /** Opening a hand over a slot: the object it holds goes back to that slot. */
    static Grip putBack(boolean offhand, int slot) {
        return new Grip(offhand, Grip.INTO_SLOT - slot);
    }

    private static void buzz(HandType hand, int micros) {
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(hand, micros);
    }

    /** Draw the ring, where it opened, turned to face the head. */
    static void render(RenderLevelStageEvent event) {
        if (!open || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var game = Minecraft.getInstance();
        var player = game.player;
        if (player == null) return;
        PoseStack pose = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        var buffers = game.renderBuffers().bufferSource();
        Quaternionf face = new Quaternionf().setFromNormalized(new Matrix3f(ACROSS, UP, NORMAL));
        VertexConsumer ring = buffers.getBuffer(RenderType.entityTranslucent(RING));
        int light = LightTexture.pack(15, 15);
        for (int sector = 0; sector < SECTORS; sector++) {
            int slot = SLOT_OF[sector];
            if (slot == -2) continue;
            Vec3 at = place(sector);
            boolean hovered = slot >= 0 && (slot == hoverMain || slot == hoverOff);
            float size = slot >= 0 ? SLOT : SLOT * 0.6f;
            int r = 255, g = hovered ? 230 : 255, b = hovered ? 110 : 255, a = slot >= 0 ? 255 : 110;
            quad(ring, pose, at.subtract(camera), size * (hovered ? 1.15f : 1f), r, g, b, a, light);
        }
        buffers.endBatch(RenderType.entityTranslucent(RING));
        for (int sector = 0; sector < SECTORS; sector++) {
            int slot = SLOT_OF[sector];
            if (slot < 0) continue;
            ItemStack stack = player.getInventory().getItem(slot);
            if (stack.isEmpty()) continue;
            boolean hovered = slot == hoverMain || slot == hoverOff;
            Vec3 at = place(sector).add(NORMAL.x * 0.02, NORMAL.y * 0.02, NORMAL.z * 0.02).subtract(camera);
            float size = SLOT * (hovered ? 1.5f : 1.25f);
            pose.pushPose();
            pose.translate(at.x, at.y, at.z);
            pose.mulPose(face);
            pose.scale(size, size, size);
            game.getItemRenderer().renderStatic(stack, ItemDisplayContext.FIXED, light, OverlayTexture.NO_OVERLAY, pose, buffers,
                game.level, 0);
            pose.popPose();
        }
        buffers.endBatch();
    }

    /** A square of the ring's picture, facing the head, centred at {@code at} (already relative to the camera). */
    private static void quad(VertexConsumer buffer, PoseStack pose, Vec3 at, float half, int r, int g, int b, int a, int light) {
        var last = pose.last();
        float[][] corner = {{-1, -1, 0, 1}, {1, -1, 1, 1}, {1, 1, 1, 0}, {-1, 1, 0, 0}};
        for (float[] c : corner) {
            float x = (float) at.x + (ACROSS.x * c[0] + UP.x * c[1]) * half;
            float y = (float) at.y + (ACROSS.y * c[0] + UP.y * c[1]) * half;
            float z = (float) at.z + (ACROSS.z * c[0] + UP.z * c[1]) * half;
            buffer.addVertex(last, x, y, z).setColor(r, g, b, a).setUv(c[2], c[3]).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(last, NORMAL.x, NORMAL.y, NORMAL.z);
        }
    }
}
