package dev.lumaria.handson;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/**
 * A player's body stats, each 1 to 10, 5 being an ordinary person. Speed: how fast they walk and
 * pull themselves up when climbing. Strength: how heavy a ship they can lift or shove, and how hard they throw.
 * The client sends what was chosen in the menu; the server keeps it and sends it back.
 */
public record Stats(int speed, int strength) implements CustomPacketPayload {
    public static final int MIN = 1, MAX = 10, NORMAL = 5;
    public static final Stats DEFAULT = new Stats(NORMAL, NORMAL);

    public static final Codec<Stats> CODEC = RecordCodecBuilder.create(instance -> instance.group(
        Codec.INT.fieldOf("speed").forGetter(Stats::speed),
        Codec.INT.fieldOf("strength").forGetter(Stats::strength)).apply(instance, Stats::new));
    public static final StreamCodec<ByteBuf, Stats> STREAM_CODEC = StreamCodec.composite(
        ByteBufCodecs.VAR_INT, Stats::speed, ByteBufCodecs.VAR_INT, Stats::strength, Stats::new);
    public static final Type<Stats> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "stats"));

    public static final DeferredRegister<AttachmentType<?>> ATTACHMENTS =
        DeferredRegister.create(NeoForgeRegistries.ATTACHMENT_TYPES, HandsOn.MODID);
    public static final DeferredHolder<AttachmentType<?>, AttachmentType<Stats>> ATTACHMENT = ATTACHMENTS.register("stats",
        () -> AttachmentType.builder(() -> DEFAULT).serialize(CODEC).copyOnDeath().build());

    private static final ResourceLocation SPEED_MODIFIER = ResourceLocation.fromNamespaceAndPath(HandsOn.MODID, "speed_stat");

    /** This computer's own player's stats, as the server last said. */
    private static volatile Stats mine = DEFAULT;

    /** Set by the client: opens the stats menu. */
    public static Runnable openMenu = () -> {};

    public Stats {
        speed = Mth.clamp(speed, MIN, MAX);
        strength = Mth.clamp(strength, MIN, MAX);
    }

    @Override
    public Type<Stats> type() {
        return TYPE;
    }

    /** A player's stats: kept on the player on the server, as last heard on the client. */
    public static Stats of(Player player) {
        return player instanceof ServerPlayer server ? server.getData(ATTACHMENT) : player.level().isClientSide ? mine : DEFAULT;
    }

    public static Stats mine() {
        return mine;
    }

    /** 0.6 to 1.5 times normal: walking, climbing, throwing. */
    public double speedScale() {
        return 0.5 + 0.1 * speed;
    }

    public double throwScale() {
        // A wider range than speed: a weak player hardly throws, a strong one throws well beyond normal.
        return 0.3 + 0.14 * strength;
    }

    /**
     * How much force and weight, doubling every 1.25 points: about a tenth of normal at 1,
     * 16 times at 10. So a strong player lifts ships a weak one cannot budge.
     */
    public double strengthScale() {
        return Math.pow(2, (strength - NORMAL) / 1.25);
    }

    static void register(IEventBus modBus) {
        ATTACHMENTS.register(modBus);
        modBus.addListener(Stats::registerPayload);
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerLoggedInEvent event) -> refresh(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerRespawnEvent event) -> refresh(event.getEntity()));
        NeoForge.EVENT_BUS.addListener((PlayerEvent.PlayerChangedDimensionEvent event) -> refresh(event.getEntity()));
    }

    private static void registerPayload(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional().playBidirectional(TYPE, STREAM_CODEC, (stats, context) -> {
            if (context.player() instanceof ServerPlayer player) {
                apply(player, stats);
            } else {
                mine = stats;
            }
        });
    }

    /** Never above what the server allows. */
    public Stats capped() {
        int most = HandsConfig.maxStat;
        return speed <= most && strength <= most ? this : new Stats(Math.min(speed, most), Math.min(strength, most));
    }

    /** Server: a player's new stats, held to the server's limit. */
    public static void apply(ServerPlayer player, Stats stats) {
        player.setData(ATTACHMENT, stats.capped());
        refresh(player);
    }

    /** Apply the stats to the player and tell their game. */
    private static void refresh(Player entity) {
        if (!(entity instanceof ServerPlayer player)) return;
        Stats stats = of(player).capped();
        // A limit lowered since they set theirs takes effect when they next join.
        if (!stats.equals(of(player))) player.setData(ATTACHMENT, stats);
        AttributeInstance speed = player.getAttribute(Attributes.MOVEMENT_SPEED);
        if (speed != null) {
            speed.addOrUpdateTransientModifier(new AttributeModifier(SPEED_MODIFIER, stats.speedScale() - 1,
                AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
        }
        // Only to a game that has it: a player without this mod (or with another version) cannot take the
        // message, and sending it anyway throws while they are joining.
        if (player.connection != null && player.connection.hasChannel(TYPE)) PacketDistributor.sendToPlayer(player, stats);
    }
}
