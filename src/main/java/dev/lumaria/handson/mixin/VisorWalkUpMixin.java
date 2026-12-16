package dev.lumaria.handson.mixin;

import dev.lumaria.handson.client.JukeboxStep;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Visor also lifts you when you physically walk into a block; not onto a jukebox. */
@Pseudo
@Mixin(targets = "org.vmstudio.visor.api.client.settings.VRClientSettings", remap = false)
public class VisorWalkUpMixin {
    @Inject(method = "isWalkUpEnabled", remap = false, at = @At("RETURN"), cancellable = true)
    private static void handson$notOntoJukeboxes(CallbackInfoReturnable<Boolean> result) {
        if (result.getReturnValueZ() && JukeboxStep.blocks(Minecraft.getInstance().player)) {
            result.setReturnValue(false);
        }
    }
}
