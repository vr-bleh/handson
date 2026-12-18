package dev.lumaria.handson.mixin;

import dev.lumaria.handson.HandsConfig;
import net.minecraft.world.entity.player.Inventory;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The hands stay on the end slots, so scrolling (the right stick's push in VR) no longer moves along the hotbar. */
@Mixin(Inventory.class)
public class NoHotbarScrollMixin {
    @Inject(method = "swapPaint", at = @At("HEAD"), cancellable = true)
    private void handson$noScroll(double direction, CallbackInfo callback) {
        if (HandsConfig.fixedHandSlots && HandsConfig.layoutVersion >= HandsConfig.LAYOUT) callback.cancel();
    }
}
