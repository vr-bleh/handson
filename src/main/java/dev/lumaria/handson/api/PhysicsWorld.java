package dev.lumaria.handson.api;

import dev.lumaria.handson.Profile;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import net.minecraft.world.level.Level;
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

    /** Client: what this computer's player is in charge of. */
    private static final Set<PhysicsEntity> OURS = new LinkedHashSet<>();

    static void ours(PhysicsEntity thing) {
        OURS.add(thing);
    }

    private static void tickOurs(Level level) {
        OURS.removeIf(thing -> thing.isRemoved() || thing.level() != level || !thing.flying());
        if (OURS.isEmpty()) return;
        Map<PhysicsEntity, DiscBody> bodies = new LinkedHashMap<>();
        for (PhysicsEntity thing : OURS) bodies.put(thing, thing.loadFlight());
        for (PhysicsEntity thing : OURS) {
            for (PhysicsEntity other : level.getEntitiesOfClass(PhysicsEntity.class,
                    thing.getBoundingBox().inflate(0.8), found -> !found.isRemoved())) {
                if (!bodies.containsKey(other)) bodies.put(other, other.loadAsNeighbour());
            }
        }
        List<PhysicsEntity> mine = new ArrayList<>(OURS);
        DiscBody.simulate(new ArrayList<>(bodies.values()), PhysicsEntity.solidsOf(level));
        bodies.forEach((thing, body) -> {
            if (mine.contains(thing)) {
                thing.flew(body, bodies.values());
            } else if (!body.fixed && body.bumped && thing.takeOver(body)) {
                // What ours knocks becomes ours too, so it reacts at once and there is no second opinion.
                OURS.add(thing);
            }
        });
    }

    static void queue(ServerLevel level, Move move) {
        WAITING.computeIfAbsent(level, key -> new LinkedHashMap<>()).put(move.thing(), move);
    }

    private static void tick(LevelTickEvent.Post event) {
        long t = Profile.start();
        try {
            tickWork(event);
        } finally {
            Profile.end("physics.tick", t);
        }
    }

    private static void tickWork(LevelTickEvent.Post event) {
        if (!(event.getLevel() instanceof ServerLevel level)) {
            tickOurs(event.getLevel());
            return;
        }
        Map<PhysicsEntity, Move> moves = WAITING.remove(level);
        if (moves == null) return;
        moves.keySet().removeIf(thing -> thing.isRemoved() || thing.level() != level || thing.isHeld() || thing.isOwned());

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
        Profile.count("awake.objects", moves.size());
        Profile.count("bodies.total", bodies.size());
        PhysicsEntity any = bodies.keySet().iterator().next();
        DiscBody.simulate(new ArrayList<>(bodies.values()), PhysicsEntity.solidsOf(level));

        bodies.forEach((thing, body) -> {
            Move move = moves.get(thing);
            if (move != null) {
                thing.store(body, move.pulled(), move.touched(), bodies.values());
            } else if (!body.fixed && (body.velocity.length() > 0.03 || body.spin.length() > 0.15)) {
                // Knocked: it wakes. Only brushed (a neighbour resting on it, or settling against it) it stays asleep;
                // waking on every touch kept whole piles awake for good, each one waking the next.
                thing.wake();
                thing.store(body, false, false, bodies.values());
            }
        });
    }
}
