package dev.lumaria.handson.mixin;

import dev.lumaria.handson.client.JukeboxStep;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Nor does it jump up onto one by itself. */
@Mixin(LocalPlayer.class)
public class AutoJumpMixin {
    @Inject(method = "canAutoJump", at = @At("HEAD"), cancellable = true)
    private void handson$notOntoJukeboxes(CallbackInfoReturnable<Boolean> result) {
        if (JukeboxStep.blocks((LocalPlayer) (Object) this)) result.setReturnValue(false);
    }
}
