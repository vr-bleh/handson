package dev.lumaria.handson.mixin;

import dev.lumaria.handson.PlacedItem;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * When a record that was pushed in by hand finishes, it comes back up. Ones put in by hoppers or by
 * right-clicking are left alone, so machines built on jukeboxes still work.
 */
@Mixin(JukeboxBlockEntity.class)
public class JukeboxSongEndMixin {
    @Unique
    private boolean handson$wasPlaying;

    @Inject(method = "tick", at = @At("TAIL"))
    private static void handson$popWhenDone(Level level, BlockPos pos, BlockState state, JukeboxBlockEntity box,
                                            CallbackInfo callback) {
        if (level.isClientSide) return;
        JukeboxSongEndMixin self = (JukeboxSongEndMixin) (Object) box;
        boolean playing = box.getSongPlayer().isPlaying();
        if (self.handson$wasPlaying && !playing && box.getPersistentData().getBoolean(PlacedItem.BY_HAND)) {
            PlacedItem.popOut(level, pos, 0f);
        }
        self.handson$wasPlaying = playing;
    }
}
