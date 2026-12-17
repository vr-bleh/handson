package dev.lumaria.handson.mixin;

import dev.lumaria.handson.Eject;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * However a jukebox goes (broken by a player, blown up, pushed), make sure its song stops on every screen: with
 * the record in one of our discs and not in the jukebox, the game would otherwise have nothing to stop.
 */
@Mixin(JukeboxBlock.class)
public class JukeboxRemovedMixin {
    @Inject(method = "onRemove", at = @At("HEAD"))
    private void handson$stopTheSong(BlockState state, Level level, BlockPos pos, BlockState newState, boolean moving,
                                     CallbackInfo callback) {
        if (!state.is(newState.getBlock())) Eject.stopAgain(level, pos);
    }
}
