package dev.lumaria.handson.mixin;

import dev.lumaria.handson.Sockets;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.ChiseledBookShelfBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A chiseled bookshelf's comparator signal is the game's own (the slot last touched) plus one for every book object resting
 * in its recesses, up to 15. With no loose books it is exactly the game's.
 */
@Mixin(ChiseledBookShelfBlock.class)
public class ShelfSignalMixin {
    @Inject(method = "getAnalogOutputSignal", at = @At("RETURN"), cancellable = true)
    private void handson$countRestingBooks(BlockState state, Level level, BlockPos pos, CallbackInfoReturnable<Integer> result) {
        int resting = Sockets.restingBooks(level, pos);
        if (resting > 0) result.setReturnValue(Math.min(15, result.getReturnValueI() + resting));
    }
}
