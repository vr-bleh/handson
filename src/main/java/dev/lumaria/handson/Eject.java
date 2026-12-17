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
import net.minecraft.world.level.block.entity.JukeboxBlockEntity;
import dev.lumaria.handson.api.PhysicsEntity;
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
    /** Set on a jukebox when a record is pushed in by hand: the game tick it went in. */
    public static final String INSERTED_AT = "handson_inserted_at";
    /** After a record goes in, hits on the top are ignored this long: the hand is still coming down. */
    private static final int SETTLE_TICKS = 20;
    /** The song's "stop" is repeated this many ticks later. */
    private static final int STOP_AGAIN_TICKS = 12;

    private record Stop(BlockPos pos, int left) {}

    private static final Map<Level, java.util.List<Stop>> STOPS = new HashMap<>();

    private Eject() {}

    static void register() {
        NeoForge.EVENT_BUS.addListener(Eject::punch);
        NeoForge.EVENT_BUS.addListener(Eject::slap);
        NeoForge.EVENT_BUS.addListener(Eject::repeatStops);
    }

    /** The attack button (or a swing in VR) on the top of a jukebox that has a record. */
    private static void punch(PlayerInteractEvent.LeftClickBlock event) {
        Level level = event.getLevel();
        BlockState state = level.getBlockState(event.getPos());
        if (event.getFace() != Direction.UP || !state.is(Blocks.JUKEBOX)) return;
        boolean full = state.getValue(JukeboxBlock.HAS_RECORD);
        boolean settling = justInserted(level, event.getPos());
        // Also while the swing that popped it carries on: in creative that would break the jukebox.
        boolean justPopped = level.getGameTime() - LAST.getOrDefault(event.getEntity().getUUID(), -100L) < 15;
        if (!full && !justPopped && !settling) return;
        event.setCanceled(true);
        if (full && !settling && !level.isClientSide) pop(level, event.getPos(), event.getEntity().getUUID(), event.getEntity().getYRot());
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
            if (recent || PhysicsEntity.inHand(player, hand) != null) continue;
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

    private static boolean justInserted(Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof JukeboxBlockEntity box
            && level.getGameTime() - box.getPersistentData().getLong(INSERTED_AT) < SETTLE_TICKS;
    }

    /**
     * Send the "stop the song" signal again shortly. The game sends it once; if it reaches a screen before the
     * song has really started there, nothing stops, and the music plays on with nothing in the jukebox.
     */
    public static void stopAgain(Level level, BlockPos pos) {
        if (level.isClientSide) return;
        level.levelEvent(1011, pos, 0);
        STOPS.computeIfAbsent(level, key -> new java.util.ArrayList<>()).add(new Stop(pos.immutable(), STOP_AGAIN_TICKS));
    }

    /** How many repeated stops are waiting for that jukebox, for tests. */
    public static int pendingStops(Level level, BlockPos pos) {
        return (int) STOPS.getOrDefault(level, java.util.List.of()).stream().filter(stop -> stop.pos().equals(pos)).count();
    }

    private static void repeatStops(net.neoforged.neoforge.event.tick.LevelTickEvent.Post event) {
        Level level = event.getLevel();
        java.util.List<Stop> waiting = STOPS.get(level);
        if (waiting == null || waiting.isEmpty()) return;
        java.util.List<Stop> next = new java.util.ArrayList<>();
        for (Stop stop : waiting) {
            if (stop.left() > 1) {
                next.add(new Stop(stop.pos(), stop.left() - 1));
            } else if (!(level.getBlockEntity(stop.pos()) instanceof JukeboxBlockEntity box)
                    || !box.getSongPlayer().isPlaying()) {
                level.levelEvent(1011, stop.pos(), 0);
            }
        }
        if (next.isEmpty()) STOPS.remove(level);
        else STOPS.put(level, next);
    }

    /** A hit by a player: pops the record, unless one has only just been pushed in. */
    public static void pop(Level level, BlockPos pos, UUID by, float yaw) {
        if (justInserted(level, pos)) return;
        if (PlacedItem.popOut(level, pos, yaw)) LAST.put(by, level.getGameTime());
    }
}
