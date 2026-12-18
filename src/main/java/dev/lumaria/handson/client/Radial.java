package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.EnumSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix3f;
import org.joml.Quaternionf;
import org.joml.Vector2f;
import org.joml.Vector3f;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.player.pose.PlayerPoseType;
import org.vmstudio.visor.api.common.HandType;

/**
 * The radial hotbar: click the right stick and a ring of the hotbar's items opens beside the right hand; push the stick
 * towards one and click again to put it in the right hand (hold the left grip as you click for the left hand). The two end
 * slots of the hotbar are the hands, so the ring shows the seven between. Four sectors, up, right, down and left, are kept
 * for quick actions.
 */
final class Radial {
    private Radial() {}

    /** Twelve sectors of 30 degrees, clockwise from up: a quick action at each quarter, the hotbar slots 1 to 7 between. */
    private static final int SECTORS = 12;
    /** The hotbar slot (0 to 8) of each sector, or -1 for a quick action and -2 for nothing yet. */
    private static final int[] SLOT_OF = {-1, 1, 2, -1, 3, 4, -1, 5, 6, -1, 7, -2};
    /** The hands: the left is the first slot, the right the last. */
    static final int LEFT_HAND = 0, RIGHT_HAND = 8;

    private static boolean open;
    private static int selected = -1;
    private static final Vector2f STICK = new Vector2f();
    /** Hands whose grips are held right now, for choosing which hand an item goes to. */
    static final EnumSet<HandType> GRIPS = EnumSet.noneOf(HandType.class);

    static boolean isOpen() {
        return open;
    }

    /** The right stick was clicked: open the ring, or put the chosen item in a hand. */
    static void clicked() {
        var player = Minecraft.getInstance().player;
        if (player == null) return;
        if (!open) {
            open = true;
            selected = -1;
            haptic(1200);
            return;
        }
        int slot = selected >= 0 ? SLOT_OF[selected] : -1;
        if (slot >= 0) {
            int hand = GRIPS.contains(HandType.OFFHAND) ? LEFT_HAND : RIGHT_HAND;
            moveToHand(player, slot, hand);
            haptic(2500);
        }
        // A click on a quick action, or in the middle, just closes it.
        open = false;
    }

    /** The right stick moved. */
    static void stick(Vector2f state) {
        STICK.set(state);
        if (!open) return;
        int now = -1;
        if (state.length() > 0.55f) {
            double angle = Math.toDegrees(Math.atan2(state.x, state.y));
            if (angle < 0) angle += 360;
            now = (int) Math.round(angle / (360.0 / SECTORS)) % SECTORS;
        }
        if (now != selected) {
            selected = now;
            if (now >= 0) haptic(600);
        }
    }

    /** Swap the item in a hotbar slot with the one in a hand's slot, the way the game's own swap keys do. */
    private static void moveToHand(LocalPlayer player, int slot, int hand) {
        var game = Minecraft.getInstance();
        if (game.gameMode == null || slot == hand) return;
        game.gameMode.handleInventoryMouseClick(player.inventoryMenu.containerId, 36 + slot, hand, ClickType.SWAP, player);
    }

    private static void haptic(int micros) {
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(HandType.MAIN, micros);
    }

    /** Draw the ring beside the right hand, turned to face the head. */
    static void render(RenderLevelStageEvent event) {
        if (!open || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var game = Minecraft.getInstance();
        var player = game.player;
        var local = VisorAPI.client().getVRLocalPlayer();
        if (player == null || local == null) return;
        var poses = local.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return;
        Vec3 hand = poses.getHand(HandType.MAIN).getPositionVec3();
        Vec3 head = poses.getHmd().getPositionVec3();
        Vec3 centre = hand.add(0, 0.12, 0);
        Vector3f toHead = new Vector3f((float) (head.x - centre.x), (float) (head.y - centre.y), (float) (head.z - centre.z));
        if (toHead.lengthSquared() < 1.0e-4f) return;
        toHead.normalize();
        Vector3f across = new Vector3f(0, 1, 0).cross(toHead).normalize();
        Vector3f up = new Vector3f(toHead).cross(across).normalize();
        Quaternionf face = new Quaternionf().setFromNormalized(new Matrix3f(across, up, toHead));

        PoseStack pose = event.getPoseStack();
        Vec3 camera = event.getCamera().getPosition();
        var buffers = game.renderBuffers().bufferSource();
        float radius = 0.22f;
        for (int sector = 0; sector < SECTORS; sector++) {
            int slot = SLOT_OF[sector];
            if (slot == -2) continue;
            double angle = Math.toRadians(sector * (360.0 / SECTORS));
            float x = (float) Math.sin(angle) * radius, y = (float) Math.cos(angle) * radius;
            Vector3f at = new Vector3f(across).mul(x).add(new Vector3f(up).mul(y));
            ItemStack stack = slot >= 0 ? player.getInventory().getItem(slot) : new ItemStack(Items.GRAY_STAINED_GLASS_PANE);
            boolean chosen = sector == selected;
            float size = (slot >= 0 ? 0.075f : 0.04f) * (chosen ? 1.5f : 1f);
            pose.pushPose();
            pose.translate(centre.x + at.x - camera.x, centre.y + at.y - camera.y, centre.z + at.z - camera.z);
            pose.mulPose(face);
            pose.scale(size, size, size);
            if (!stack.isEmpty()) {
                game.getItemRenderer().renderStatic(stack, ItemDisplayContext.GUI, LightTexture.FULL_BRIGHT,
                    OverlayTexture.NO_OVERLAY, pose, buffers, game.level, 0);
            }
            pose.popPose();
        }
        buffers.endBatch();
    }
}
