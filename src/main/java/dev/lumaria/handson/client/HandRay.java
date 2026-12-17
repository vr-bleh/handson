package dev.lumaria.handson.client;

import java.util.function.Supplier;
import net.minecraft.world.phys.Vec3;

/** Where the main hand points, for add-ons: the hand's position and its direction, or null outside VR. */
public final class HandRay {
    public static Supplier<Vec3[]> main = () -> null;

    private HandRay() {}
}
