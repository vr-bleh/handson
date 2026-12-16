package dev.lumaria.handson.mixin;

import dev.lumaria.handson.client.JukeboxStep;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Beside a jukebox, our player steps no higher than usual, whatever Visor has raised it to. */
@Mixin(LivingEntity.class)
public class StepHeightMixin {
    @Inject(method = "maxUpStep", at = @At("RETURN"), cancellable = true)
    private void handson$notOntoJukeboxes(CallbackInfoReturnable<Float> result) {
        if (result.getReturnValueF() > 0.6f && JukeboxStep.blocks((LivingEntity) (Object) this)) {
            result.setReturnValue(0.6f);
        }
    }
}
