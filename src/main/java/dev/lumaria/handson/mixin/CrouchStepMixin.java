package dev.lumaria.handson.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A crouching player has the usual step height, whatever Visor has raised it to. The game holds a crouching player back at
 * an edge only if the drop is more than the step height, so with a raised one a crouch let you walk off a one block drop.
 */
@Mixin(LivingEntity.class)
public class CrouchStepMixin {
    @Inject(method = "maxUpStep", at = @At("RETURN"), cancellable = true)
    private void handson$usualWhenCrouching(CallbackInfoReturnable<Float> result) {
        if (result.getReturnValueF() > 0.6f && (Object) this instanceof Player player && player.isShiftKeyDown()) {
            result.setReturnValue(0.6f);
        }
    }
}
