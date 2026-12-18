package dev.lumaria.handson;

import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** What a player chose in the menu of an object lying in the world. Checked by the server. */
public record Choice(int target, int what) implements CustomPacketPayload {
    /** Keep it where it is (deco), or let it go like any dropped item again. */
    public static final int TOGGLE_DECO = 0;
    /** Take it into the inventory. */
    public static final int PICK_UP = 1;
    /** Freeze it where it is (it stays, in the air if need be), or let it go again. */
    public static final int FREEZE = 2;

    public static final Type<Choice> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "choice"));
    public static final StreamCodec<ByteBuf, Choice> CODEC = StreamCodec.composite(
        ByteBufCodecs.INT, Choice::target, ByteBufCodecs.INT, Choice::what, Choice::new);

    @Override
    public Type<Choice> type() {
        return TYPE;
    }

    static void register(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playToServer(TYPE, CODEC, (choice, context) -> {
            if (context.player() instanceof ServerPlayer player) choice.apply(player);
        });
    }

    /** Runs on the server: only for an object that is near, not held, and not in a jukebox. */
    public void apply(ServerPlayer player) {
        if (player.isSpectator() || !player.isAlive()) return;
        if (!(player.level().getEntity(target) instanceof PlacedItem object) || object.isHeld() || object.isFixture()
            || object.distanceToSqr(player.getEyePosition()) > 36) {
            return;
        }
        boolean turningOn = what == TOGGLE_DECO && !object.isDeco() || what == FREEZE && !object.isFrozen();
        if (turningOn) {
            String refusal = object.decoRefusal(player);
            if (refusal != null) {
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(refusal), true);
                return;
            }
        }
        if (what == TOGGLE_DECO) object.setDecoBy(player, !object.isDeco());
        else if (what == PICK_UP) object.pickUp(player);
        else if (what == FREEZE) object.setFrozenBy(player, !object.isFrozen());
    }
}
