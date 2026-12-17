package dev.lumaria.handson.client;

import dev.lumaria.handson.Hold;
import dev.lumaria.handson.Ships;
import dev.lumaria.handson.Stats;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;

/**
 * Holding a Create Aeronautics handle with the use button, by the crosshair (the hand's pointer in VR), in place of Create's own
 * two kinds of click. It is the same as a VR grip on it: one pull, as strong as your strength, between
 * a point along your aim and the handle. Hanging, it is shared by weight; braced, only the ship moves.
 */
public final class HandleClick {
    /** At speed 5, the fastest the body is pulled along, in blocks a tick. */
    private static final double FASTEST = 0.45;
    private static final double SLIP = 4;

    /** Set when Visor is there: the main hand's position and pointing direction, or null when not in VR. */
    public static java.util.function.Supplier<Vec3[]> handRay = () -> null;

    private static Ships.Anchor held;
    private static double reach;

    private HandleClick() {}

    static {
        NeoForge.EVENT_BUS.addListener(HandleClick::tick);
    }

    /** Called instead of Create's own start; true if it is held now. */
    public static boolean start(Level level, LocalPlayer player, BlockPos pos) {
        if (held != null || !level.isClientSide) return held != null;
        Ships.Anchor anchor = Ships.handle(level, pos);
        Vec3 bar = Ships.world(level, anchor);
        if (bar == null) return false;
        held = anchor;
        reach = Math.max(1, Math.min(2.5, bar.distanceTo(origin(player)[0])));
        Hold.Heft.mine = 1f;
        player.swing(net.minecraft.world.InteractionHand.MAIN_HAND);
        PacketDistributor.sendToServer(new Hold(Hold.LOOKING, true, Optional.of(pos), (float) reach));
        return true;
    }

    /** Where the pull aims from: the VR hand's pointer, else the eyes. */
    private static Vec3[] origin(LocalPlayer player) {
        Vec3[] ray = handRay.get();
        return ray != null ? ray : new Vec3[] {player.getEyePosition(), player.getLookAngle()};
    }

    private static void stop() {
        if (held == null) return;
        held = null;
        if (Minecraft.getInstance().getConnection() != null) {
            PacketDistributor.sendToServer(new Hold(Hold.LOOKING, false, Optional.empty()));
        }
    }

    private static void tick(ClientTickEvent.Pre event) {
        if (held == null) return;
        Minecraft minecraft = Minecraft.getInstance();
        LocalPlayer player = minecraft.player;
        if (player == null || !player.isAlive() || player.isSpectator() || player.isPassenger()
            || !minecraft.options.keyUse.isDown() || minecraft.screen != null) {
            stop();
            return;
        }
        Vec3 bar = Ships.world(player.level(), held);
        Vec3[] ray = origin(player);
        Vec3 hand = ray[0].add(ray[1].scale(reach));
        if (bar == null || bar.distanceTo(hand) > SLIP) {
            stop();
            return;
        }
        // Braced on something other than its ship: the pull moves the ship, which the server does.
        if (held.ship() != null && (Ships.braced(player) || player.getAbilities().flying)
            && !Ships.standingOn(player, held.ship())) {
            return;
        }
        double share = held.ship() == null ? 1 : Hold.Heft.mine;
        Vec3 pull = bar.subtract(hand).scale(share);
        double fastest = FASTEST * Stats.mine().speedScale();
        if (pull.length() > fastest) pull = pull.scale(fastest / pull.length());
        player.setDeltaMovement(pull);
        player.resetFallDistance();
    }
}
