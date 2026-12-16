package dev.lumaria.handson;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

/** Hitting the top of a jukebox pops its record up. */
public final class Eject {
    /** How far a hand must come down, in two ticks, to count as a hit and not a rest. */
    private static final double SLAP = 0.08;

    private static final Map<UUID, double[][]> HEIGHTS = new HashMap<>();
    private static final Map<UUID, Long> LAST = new HashMap<>();

    private Eject() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(Eject::punch);
        NeoForge.EVENT_BUS.addListener(Eject::slap);
    }

    /** The attack button (or a swing in VR) on the top of a jukebox that has a record. */
    private static void punch(PlayerInteractEvent.LeftClickBlock event) {
        Level level = event.getLevel();
        BlockState state = level.getBlockState(event.getPos());
        if (event.getFace() != Direction.UP || !state.is(Blocks.JUKEBOX)) return;
        boolean full = state.getValue(JukeboxBlock.HAS_RECORD);
        // Also while the swing that popped it carries on: in creative that would break the jukebox.
        boolean justPopped = level.getGameTime() - LAST.getOrDefault(event.getEntity().getUUID(), -100L) < 15;
        if (!full && !justPopped) return;
        event.setCanceled(true);
        if (full && !level.isClientSide) pop(level, event.getPos(), event.getEntity().getUUID(), event.getEntity().getYRot());
    }

    /** A VR hand brought down on the top. */
    private static void slap(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || !Hands.isVR(player)) return;
        double[][] heights = HEIGHTS.computeIfAbsent(player.getUUID(),
            key -> new double[][] {{-1.0e9, -1.0e9}, {-1.0e9, -1.0e9}});
        boolean recent = player.level().getGameTime() - LAST.getOrDefault(player.getUUID(), -100L) < 10;
        for (InteractionHand hand : InteractionHand.values()) {
            Vec3 real = Hands.tracked(player, hand);
            double[] past = heights[hand.ordinal()];
            double older = past[0], old = past[1];
            past[0] = old;
            past[1] = real.y;
            if (recent) continue;
            BlockPos pos = BlockPos.containing(real.x, real.y - 0.1, real.z);
            if (isHit(older, old, real.y, pos.getY() + 1) && player.level().getBlockState(pos).is(Blocks.JUKEBOX)) {
                pop(player.level(), pos, player.getUUID(), player.getYRot());
            }
        }
    }

    /**
     * Whether a hand at these heights, over the last three ticks, hit a surface at {@code top}: it was
     * above, it is now at or past it, and it came fast. Two ticks are looked at because a quick slap
     * can slow, or be sampled just above the top, on the last one.
     */
    public static boolean isHit(double older, double old, double now, double top) {
        double from = Math.max(older, old);
        return from > top + 0.03 && from - top < 1 && now < top + 0.1 && from - now > SLAP;
    }

    private static void pop(Level level, BlockPos pos, UUID by, float yaw) {
        if (PlacedItem.popOut(level, pos, yaw)) LAST.put(by, level.getGameTime());
    }
}
