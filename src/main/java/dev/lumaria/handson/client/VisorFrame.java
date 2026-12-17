package dev.lumaria.handson.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.lumaria.handson.api.ObjectShape;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.render.decoration.hand.VRHandItemPose;
import org.vmstudio.visor.api.client.settings.VRClientSettings;
import org.vmstudio.visor.api.common.HandType;

/**
 * Exactly how Visor holds an item: not worked out again here, but taken from Visor itself. Visor's own chain of turns
 * from the controller, then whichever of its item poses (or a mod's) fits the item, then the model's display setting
 * for a hand. What comes out is where the item's model is, seen from the controller, and from that where an object
 * of it has to be, and how big, so that the object looks just like the item does in Visor's hand.
 */
final class VisorFrame {
    private VisorFrame() {}

    /** Where an object is in the hand, and how big (the model scale the object is drawn at). */
    record Frame(Vector3f offset, Quaternionf turn, float scale) {}

    /** The turns Visor makes between the controller and the item's place in the hand. */
    static PoseStack chain() {
        float arms = VRClientSettings.getPlayerModelArmsScale();
        PoseStack visor = new PoseStack();
        visor.scale(0.9375f, 0.9375f, 0.9375f);
        visor.mulPose(Axis.XP.rotationDegrees(-90));
        visor.mulPose(Axis.YP.rotationDegrees(180));
        visor.scale(arms, 1f, arms);
        visor.translate(0f, 0.65f, 0f);
        visor.scale(1f, arms, 1f);
        visor.translate(0f, -0.65f, 0f);
        visor.mulPose(Axis.XP.rotationDegrees(-90));
        visor.mulPose(Axis.YP.rotationDegrees(180));
        visor.translate(0f, 0.125f, 0.625f);
        return visor;
    }

    /** Visor's item poses, best first. */
    private static List<VRHandItemPose> poses() {
        var registry = VisorAPI.addonManager().getRegistries().itemPoses();
        if (registry instanceof org.vmstudio.visor.core.client.render.decoration.registry.VRHandItemPoseRegistry core) {
            return core.getSortedComponents();
        }
        List<VRHandItemPose> all = new ArrayList<>(registry.getAllComponents());
        all.sort(Comparator.comparingInt((VRHandItemPose pose) -> pose.getPriority().ordinal()));
        return all;
    }

    /** What Visor would do to the item in that hand (its own poses only, not this mod's). */
    private static void visorPose(PoseStack pose, AbstractClientPlayer player, HandType hand, ItemStack stack) {
        for (VRHandItemPose candidate : poses()) {
            if (candidate instanceof HeldDiscPose) continue;
            if (candidate.isEnabledAndCanApplyPose(player, hand, stack)) {
                candidate.applyPose(pose, player, hand, stack, 0f, 0f);
                return;
            }
        }
    }

    /** The frame, or null if it cannot be worked out (not in a world, or an item with no model). */
    static Frame of(AbstractClientPlayer player, HandType hand, ItemStack stack) {
        if (stack.isEmpty()) return null;
        try {
            boolean left = (hand == HandType.MAIN) == (player.getMainArm() == HumanoidArm.LEFT);
            PoseStack pose = chain();
            visorPose(pose, player, hand, stack);
            var model = Minecraft.getInstance().getItemRenderer().getModel(stack, player.level(), player, player.getId());
            model.getTransforms().getTransform(left ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND
                : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND).apply(left, pose);
            Matrix4f drawn = new Matrix4f(pose.last().pose());
            // The object is drawn through the "fixed" display, so that is taken off to find where it sits.
            PoseStack fixed = new PoseStack();
            model.getTransforms().getTransform(ItemDisplayContext.FIXED).apply(false, fixed);
            Matrix4f sits = drawn.mul(fixed.last().pose().invert(new Matrix4f()), new Matrix4f());
            Vector3f scale = sits.getScale(new Vector3f());
            float size = (scale.x + scale.y + scale.z) / 3f;
            if (!(size > 0.01f) || !Float.isFinite(size)) return null;
            // A block in Visor's hand is far bigger than a thing to carry around: keep it to what it was.
            if (ObjectShape.of(stack).kind() == ObjectShape.Kind.BLOCK) size = Math.min(size, ObjectShape.BLOCK.size());
            Quaternionf turn = sits.getUnnormalizedRotation(new Quaternionf()).normalize();
            Vector3f offset = sits.getTranslation(new Vector3f());
            return new Frame(offset, turn, size);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
