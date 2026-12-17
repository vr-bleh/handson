package dev.lumaria.handson.api;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.lumaria.handson.HandsOn;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.ExtraCodecs;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Where a held object sits in the hand: its middle and how it is turned, both measured from
 * the controller. Stored on the held item, so it stays where it was grabbed.
 */
public record HeldGrip(Vector3f offset, Quaternionf turn) {
    public static final Codec<HeldGrip> CODEC = RecordCodecBuilder.create(group -> group.group(
        ExtraCodecs.VECTOR3F.fieldOf("offset").forGetter(HeldGrip::offset),
        ExtraCodecs.QUATERNIONF.fieldOf("turn").forGetter(HeldGrip::turn)).apply(group, HeldGrip::new));
    public static final StreamCodec<ByteBuf, HeldGrip> STREAM_CODEC = StreamCodec.composite(
        ByteBufCodecs.VECTOR3F, HeldGrip::offset, ByteBufCodecs.QUATERNIONF, HeldGrip::turn, HeldGrip::new);

    /** For items that came from the inventory: held by the rim, out in front. */
    public static HeldGrip byTheRim() {
        return byTheRim(ObjectShape.DISC);
    }

    /** The same for whatever the item is: held by its edge, out in front of the hand. */
    public static HeldGrip byTheRim(ObjectShape shape) {
        return new HeldGrip(new Vector3f(0, 0, -shape.rim()), new Quaternionf().rotationY((float) (Math.PI / 2)));
    }

    /** A grip that keeps something where it is: its pose in the world, seen from the hand. */
    public static HeldGrip from(Vector3f handToMiddle, Quaternionf objectTurn, Quaternionf handTurn) {
        Quaternionf back = new Quaternionf(handTurn).conjugate();
        return new HeldGrip(back.transform(new Vector3f(handToMiddle)), new Quaternionf(back).mul(objectTurn).normalize());
    }
}
