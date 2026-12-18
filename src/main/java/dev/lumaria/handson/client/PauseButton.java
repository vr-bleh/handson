package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Vector3f;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.player.pose.PlayerPoseType;
import org.vmstudio.visor.api.common.HandType;

/**
 * The pause menu as a button on the back of the left wrist: look at your wrist and touch the button with the right hand. It
 * is only drawn while you look at it, so it is never in the way, and it takes a touch (the hand has to come to it and
 * leave again) rather than a press of a controller button, which frees that button.
 */
final class PauseButton {
    private PauseButton() {}

    private static final ResourceLocation RING = ResourceLocation.fromNamespaceAndPath("handson", "textures/gui/slot_ring.png");
    private static final ResourceLocation ICON = ResourceLocation.fromNamespaceAndPath("handson", "textures/gui/pause.png");
    /** Where it sits, from the left controller, in the controller's own frame: a hand's length back along the forearm. */
    private static final Vector3f OFFSET = new Vector3f(0f, 0.045f, 0.13f);
    private static final float SIZE = 0.032f;
    /** How near the right hand has to come to touch it. */
    private static final double TOUCH = 0.035;

    private static boolean seen, touching;
    private static Vec3 where = Vec3.ZERO;
    private static long lastPress = -100;

    /** Called each client tick: work out where it is, whether it is looked at, and whether it is touched. */
    static void tick() {
        seen = false;
        var game = Minecraft.getInstance();
        var local = VisorAPI.client().getVRLocalPlayer();
        if (game.player == null || game.level == null || local == null || local.getPoseData() == null || game.screen != null) {
            touching = false;
            return;
        }
        var poses = local.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return;
        var wrist = poses.getHand(HandType.OFFHAND);
        Vector3f back = wrist.getRotation().getNormalizedRotation(new org.joml.Quaternionf()).transform(new Vector3f(OFFSET));
        where = wrist.getPositionVec3().add(HandCollision.offset(HandType.OFFHAND)).add(back.x, back.y, back.z);
        Vec3 head = poses.getHmd().getPositionVec3();
        Vec3 toIt = where.subtract(head).normalize();
        // Only when the wrist is looked at: within about thirty degrees of where the head points.
        seen = toIt.dot(poses.getHmd().getDirectionVec3().normalize()) > 0.86;
        if (!seen) {
            touching = false;
            return;
        }
        Vec3 finger = poses.getHand(HandType.MAIN).getPositionVec3().add(HandCollision.offset(HandType.MAIN));
        boolean near = finger.distanceTo(where) <= TOUCH;
        long now = game.level.getGameTime();
        if (near && !touching && now - lastPress > 20) {
            lastPress = now;
            VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(HandType.MAIN, 2500);
            game.execute(() -> game.pauseGame(false));
        }
        touching = near;
    }

    static void render(RenderLevelStageEvent event) {
        if (!seen || event.getStage() != RenderLevelStageEvent.Stage.AFTER_ENTITIES) return;
        var game = Minecraft.getInstance();
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null) return;
        var poses = local.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return;
        Vec3 head = poses.getHmd().getPositionVec3();
        Vector3f normal = new Vector3f((float) (head.x - where.x), (float) (head.y - where.y), (float) (head.z - where.z)).normalize();
        Vector3f across = new Vector3f(0, 1, 0).cross(normal).normalize();
        Vector3f up = new Vector3f(normal).cross(across).normalize();
        Vec3 at = where.subtract(event.getCamera().getPosition());
        PoseStack pose = event.getPoseStack();
        var buffers = game.renderBuffers().bufferSource();
        int light = LightTexture.pack(15, 15);
        int tint = touching ? 120 : 255;
        quad(buffers.getBuffer(RenderType.entityTranslucent(RING)), pose, at, across, up, normal, SIZE, 255, 255, tint, 255, light);
        buffers.endBatch(RenderType.entityTranslucent(RING));
        quad(buffers.getBuffer(RenderType.entityTranslucent(ICON)), pose, at, across, up, normal, SIZE * 0.8f, 255, 255, tint, 255, light);
        buffers.endBatch(RenderType.entityTranslucent(ICON));
    }

    private static void quad(VertexConsumer buffer, PoseStack pose, Vec3 at, Vector3f across, Vector3f up, Vector3f normal, float half,
                             int r, int g, int b, int a, int light) {
        var last = pose.last();
        float[][] corner = {{-1, -1, 0, 1}, {1, -1, 1, 1}, {1, 1, 1, 0}, {-1, 1, 0, 0}};
        for (float[] c : corner) {
            float x = (float) at.x + (across.x * c[0] + up.x * c[1]) * half;
            float y = (float) at.y + (across.y * c[0] + up.y * c[1]) * half;
            float z = (float) at.z + (across.z * c[0] + up.z * c[1]) * half;
            buffer.addVertex(last, x, y, z).setColor(r, g, b, a).setUv(c[2], c[3]).setOverlay(OverlayTexture.NO_OVERLAY)
                .setLight(light).setNormal(last, normal.x, normal.y, normal.z);
        }
    }
}
