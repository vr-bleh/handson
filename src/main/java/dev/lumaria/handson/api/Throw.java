package dev.lumaria.handson.api;

import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** How something leaves a hand. Both the server and the thrower's screen use this, so they agree. */
public final class Throw {
    private static final double FASTEST = 1.5;
    private static final float FASTEST_SPIN = 1.2f;

    private Throw() {}

    public static Vec3 velocity(Vec3 hand) {
        double speed = hand.length();
        return speed > FASTEST ? hand.scale(FASTEST / speed) : hand;
    }

    /** It keeps the hand's twist. A real throw also tumbles forward; a gentle drop does not. */
    public static Vector3f spin(Vector3f twist, Vec3 velocity) {
        Vector3f turning = new Vector3f(twist);
        double speed = velocity.length();
        if (speed > 0.25) {
            Vector3f across = new Vector3f(0, 1, 0).cross(velocity.toVector3f());
            if (across.lengthSquared() > 1.0e-6f) turning.add(across.normalize((float) Math.min(speed, 1.0) * 0.6f));
        }
        if (turning.length() > FASTEST_SPIN) turning.normalize(FASTEST_SPIN);
        return turning;
    }
}
