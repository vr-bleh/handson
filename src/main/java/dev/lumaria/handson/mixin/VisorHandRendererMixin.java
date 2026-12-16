package dev.lumaria.handson.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.lumaria.handson.client.ArmRenderer;
import dev.lumaria.handson.client.HandCollision;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.vmstudio.visor.api.client.player.VRClientPlayer;
import org.vmstudio.visor.api.client.render.VRRenderPass;
import org.vmstudio.visor.api.client.render.decoration.hand.HandRenderState;
import org.vmstudio.visor.api.common.HandType;

/**
 * Moves the drawn hand, and so its arm and held item, to where it can actually be. Written for
 * Visor 0.6.1: it goes in just before the hand is placed, while the axes are still the world's.
 */
@Pseudo
@Mixin(targets = "org.vmstudio.visor.core.client.render.decoration.hand.VRHandRenderer", remap = false)
public class VisorHandRendererMixin {
    @Inject(method = "renderHand", remap = false, at = @At(value = "INVOKE", remap = false,
        target = "Lorg/vmstudio/visor/core/client/render/helpers/RenderPoseHelper;applyHandPose("
            + "Lorg/vmstudio/visor/api/common/HandType;Lcom/mojang/blaze3d/vertex/PoseStack;)V"))
    private void handson$stopAtSurfaces(HandType hand, HandRenderState state, boolean flag, VRRenderPass pass,
                                        PoseStack pose, float partialTick, CallbackInfo callback) {
        if (!state.isWorldHand()) return;
        Vec3 offset = HandCollision.update(hand);
        // Before the hand is moved: our arm is measured from the camera, not from the hand.
        ArmRenderer.draw(hand, pose, pass);
        pose.translate(offset.x, offset.y, offset.z);
    }

    /** Ours was just drawn in its place. If it was not, Visor's stays. */
    @Inject(method = "renderWorldArm", remap = false, at = @At("HEAD"), cancellable = true)
    private void handson$replaceArm(AbstractClientPlayer player, VRClientPlayer vr, PoseStack pose,
                                    MultiBufferSource buffers, int light, float equip, float swing, HumanoidArm arm,
                                    CallbackInfo callback) {
        HandType hand = arm == player.getMainArm() ? HandType.MAIN : HandType.OFFHAND;
        if (ArmRenderer.drew(hand)) callback.cancel();
    }
}
