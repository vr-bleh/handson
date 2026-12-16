package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.lumaria.handson.api.Arm;
import dev.lumaria.handson.api.HandBody;
import com.mojang.logging.LogUtils;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Set;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.vmstudio.visor.core.client.render.helpers.RenderPoseHelper;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.VRStateMode;
import org.vmstudio.visor.api.client.player.pose.PlayerPoseType;
import org.vmstudio.visor.api.client.render.VRRenderPass;
import org.vmstudio.visor.api.common.HandType;
import org.vmstudio.visor.api.common.player.VRPose;

/** The player's own two arms, with elbows, wearing their skin. They replace Visor's one-piece arm. */
public final class ArmRenderer {
    private static final Map<HandType, Arm> ARMS = new EnumMap<>(HandType.class);
    private static final Map<HandType, Long> LAST = new EnumMap<>(HandType.class);
    private static final float THICK = 0.055f;

    private ArmRenderer() {}

    /** Whether these arms stand in for Visor's right now. */
    public static boolean drawing() {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player == null || player.isSpectator() || player.isPassenger() || player.isInvisible()) return false;
        VRStateMode state = VisorAPI.clientState().stateMode();
        return state == VRStateMode.ACTIVE || state == VRStateMode.FOCUSED;
    }

    private static final Set<HandType> DRAWN = EnumSet.noneOf(HandType.class);
    private static long reported;

    /** Whether this hand's arm was drawn just now, so Visor's can be left out. */
    public static boolean drew(HandType hand) {
        return DRAWN.contains(hand);
    }

    /**
     * Draw one arm in the same pass Visor draws its hands in. {@code stack} holds only the camera's
     * turn: positions given to it are in the world's directions, measured from the camera.
     */
    public static void draw(HandType hand, PoseStack stack, VRRenderPass pass) {
        DRAWN.remove(hand);
        if (!drawing()) return;
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null) return;
        var poses = local.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return;
        Vector3fc eye = RenderPoseHelper.getCameraPosition(pass, poses);
        Vec3 camera = new Vec3(eye.x(), eye.y(), eye.z());

        Vec3 head = poses.getHmd().getPositionVec3();
        Vec3 facing = poses.getHmd().getDirectionVec3();
        VRPose pose = poses.getHand(hand);
        Vec3 fistAt = pose.getPositionVec3().add(HandCollision.offset(hand));
        long now = System.nanoTime();
        if (now - reported > 5_000_000_000L) {
            reported = now;
            LogUtils.getLogger().info("Hands On arms: {} {} camera {} head {} hand {}", hand, pass, camera, head, fistAt);
        }
        // Not tracked: draw no arm rather than one reaching across the world.
        if (!(fistAt.distanceTo(head) <= HandBody.FARTHEST)) return;

        Vector3d forward = new Vector3d(facing.x, 0, facing.z);
        if (forward.lengthSquared() < 1.0e-4) forward.set(0, 0, 1);
        forward.normalize();
        boolean right = (hand == HandType.MAIN) == (player.getMainArm() == HumanoidArm.RIGHT);
        Quaternionf turn = pose.getRotation().getNormalizedRotation(new Quaternionf());
        Vector3d fist = new Vector3d(fistAt.x, fistAt.y, fistAt.z);
        Vector3f back = turn.transform(new Vector3f(0, 0, 1));
        Vector3d wrist = new Vector3d(fist).add(back.x * 0.07, back.y * 0.07, back.z * 0.07);
        Vector3d shoulder = Arm.shoulder(new Vector3d(head.x, head.y, head.z), forward, right);

        double seconds = Math.min(0.05, (now - LAST.getOrDefault(hand, now)) / 1.0e9);
        LAST.put(hand, now);
        Vector3d elbow = ARMS.computeIfAbsent(hand, key -> new Arm())
            .elbow(HandBody.blocks(player.level()), shoulder, wrist, forward, right, 7 * seconds);

        PlayerSkin skin = player.getSkin();
        MultiBufferSource.BufferSource buffers = Minecraft.getInstance().renderBuffers().bufferSource();
        RenderType type = RenderType.entityTranslucent(skin.texture());
        VertexConsumer out = buffers.getBuffer(type);
        int light = LevelRenderer.getLightColor(player.level(), BlockPos.containing(fistAt));
        Vector3f across = turn.transform(new Vector3f(1, 0, 0));
        Vector3f side = new Vector3f((float) -forward.z, 0, (float) forward.x);
        boolean slim = skin.model() == PlayerSkin.Model.SLIM;
        // Where this arm and its sleeve are on the skin.
        int[][] places = right ? new int[][] {{40, 16}, {40, 32}} : new int[][] {{32, 48}, {48, 48}};
        Vector3d tip = new Vector3d(fist).add(back.x * -0.05, back.y * -0.05, back.z * -0.05);
        for (int layer = 0; layer < 2; layer++) {
            float size = THICK * (layer == 0 ? 1f : 1.12f);
            int u = places[layer][0], v = places[layer][1];
            box(out, stack, camera, shoulder, elbow, side, size, u, v, slim, 0, 6, light, false);
            box(out, stack, camera, elbow, wrist, across, size * 0.94f, u, v, slim, 6, 10, light, false);
            box(out, stack, camera, wrist, tip, across, size * 0.96f, u, v, slim, 10, 12, light, true);
        }
        buffers.endBatch(type);
        DRAWN.add(hand);
    }

    /** A square tube between two points, with rows {@code from} to {@code to} of the arm's skin. */
    private static void box(VertexConsumer out, PoseStack stack, Vec3 camera, Vector3d start, Vector3d end,
                            Vector3f reference, float half, int u, int v, boolean slim, int from, int to,
                            int light, boolean cap) {
        Vector3f a = new Vector3f((float) (start.x - camera.x), (float) (start.y - camera.y), (float) (start.z - camera.z));
        Vector3f b = new Vector3f((float) (end.x - camera.x), (float) (end.y - camera.y), (float) (end.z - camera.z));
        Vector3f axis = b.sub(a, new Vector3f());
        if (axis.lengthSquared() < 1.0e-8f) return;
        axis.normalize();
        Vector3f x = new Vector3f(reference).sub(new Vector3f(axis).mul(reference.dot(axis)));
        if (x.lengthSquared() < 1.0e-6f) x.set(0, 1, 0).sub(new Vector3f(axis).mul(axis.y));
        x.normalize(half);
        Vector3f y = axis.cross(x, new Vector3f()).normalize(half);

        Vector3f[] corners = {
            new Vector3f(x).add(y), new Vector3f(x).negate().add(y),
            new Vector3f(x).negate().sub(y), new Vector3f(x).sub(y)};
        int wide = slim ? 3 : 4;
        int[] starts = {4, 4 + wide, 8 + wide, 0};
        int[] widths = {wide, 4, wide, 4};
        for (int face = 0; face < 4; face++) {
            Vector3f c = corners[face], d = corners[(face + 1) % 4];
            Vector3f normal = new Vector3f(c).add(d).normalize();
            float u0 = (u + starts[face]) / 64f, u1 = (u + starts[face] + widths[face]) / 64f;
            float v0 = (v + 4 + from) / 64f, v1 = (v + 4 + to) / 64f;
            vertex(out, stack, a.add(c, new Vector3f()), u0, v0, normal, light);
            vertex(out, stack, b.add(c, new Vector3f()), u0, v1, normal, light);
            vertex(out, stack, b.add(d, new Vector3f()), u1, v1, normal, light);
            vertex(out, stack, a.add(d, new Vector3f()), u1, v0, normal, light);
        }
        if (cap) {
            float u0 = (u + 4 + wide) / 64f, u1 = (u + 4 + wide + wide) / 64f;
            float v0 = v / 64f, v1 = (v + 4) / 64f;
            float[][] uv = {{u0, v0}, {u1, v0}, {u1, v1}, {u0, v1}};
            for (int i = 0; i < 4; i++) {
                vertex(out, stack, b.add(corners[i], new Vector3f()), uv[i][0], uv[i][1], axis, light);
            }
        }
    }

    private static void vertex(VertexConsumer out, PoseStack stack, Vector3f at, float u, float v, Vector3f normal,
                               int light) {
        out.addVertex(stack.last().pose(), at.x, at.y, at.z).setColor(-1).setUv(u, v)
            .setOverlay(OverlayTexture.NO_OVERLAY).setLight(light)
            .setNormal(stack.last(), normal.x, normal.y, normal.z);
    }
}
