package dev.lumaria.handson.mixin;

import dev.lumaria.handson.client.HandleClick;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Create Aeronautics' handle has two clicks (plain: pulled to it; crouching: move its ship). Both start
 * here; Hands On takes over with its one pull instead. Skipped if that mod is not installed.
 */
@Pseudo
@Mixin(targets = "dev.simulated_team.simulated.content.blocks.handle.ClientHandleHandler", remap = false)
public class CreateHandleMixin {
    @Inject(method = "startHold", remap = false, at = @At("HEAD"), cancellable = true, require = 0)
    private void handson$ourPull(Level level, Player player, BlockPos pos, CallbackInfo info) {
        if (player instanceof LocalPlayer local) {
            HandleClick.start(level, local, pos);
            info.cancel();
        }
    }
}
