package dev.lumaria.handson.api;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.tick.LevelTickEvent;

/** Moves all the loose objects of a world together, after they have ticked, so they can hit each other. */
public final class PhysicsWorld {
    record Move(PhysicsEntity thing, Vec3 velocity, boolean pulled, List<DiscBody.Ball> limbs, boolean touched) {}

    private static final Map<ServerLevel, Map<PhysicsEntity, Move>> WAITING = new HashMap<>();

    public static void register() {
        NeoForge.EVENT_BUS.addListener(PhysicsWorld::tick);
    }

    static void queue(ServerLevel level, Move move) {
        WAITING.computeIfAbsent(level, key -> new LinkedHashMap<>()).put(move.thing(), move);
    }

    private static void tick(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) return;
        Map<PhysicsEntity, Move> moves = WAITING.remove(level);
        if (moves == null) return;
        moves.keySet().removeIf(thing -> thing.isRemoved() || thing.level() != level || thing.isHeld());

        Map<PhysicsEntity, DiscBody> bodies = new LinkedHashMap<>();
        moves.forEach((thing, move) -> {
            DiscBody body = thing.load(move.velocity());
            body.gravity = move.pulled() ? 0 : DiscBody.GRAVITY;
            body.limbs.addAll(move.limbs());
            bodies.put(thing, body);
        });
        // Whatever they could hit: resting ones, which may be knocked awake, and held ones.
        for (PhysicsEntity thing : moves.keySet()) {
            for (PhysicsEntity other : level.getEntitiesOfClass(PhysicsEntity.class,
                    thing.getBoundingBox().inflate(0.6), found -> found != thing && !found.isRemoved())) {
                if (!bodies.containsKey(other)) bodies.put(other, other.loadAsNeighbour());
            }
        }
        if (bodies.isEmpty()) return;
        PhysicsEntity any = bodies.keySet().iterator().next();
        DiscBody.simulate(new ArrayList<>(bodies.values()), any::solidAt);

        bodies.forEach((thing, body) -> {
            Move move = moves.get(thing);
            if (move != null) {
                thing.store(body, move.pulled(), move.touched(), bodies.values());
            } else if (!body.fixed && (body.bumped || body.velocity.length() > 0.02)) {
                thing.wake();
                thing.store(body, false, true, bodies.values());
            }
        });
    }
}
