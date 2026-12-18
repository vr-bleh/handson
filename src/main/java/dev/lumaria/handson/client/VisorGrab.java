package dev.lumaria.handson.client;

import net.minecraft.world.item.ItemStack;
import dev.lumaria.handson.Profile;
import dev.lumaria.handson.Grip;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.PlacedItem;
import dev.lumaria.handson.api.DiscBody;
import dev.lumaria.handson.api.Grabbable;
import dev.lumaria.handson.api.HeldGrip;
import dev.lumaria.handson.api.PhysicsEntity;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Deque;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.JukeboxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.network.PacketDistributor;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.VRStateMode;
import org.vmstudio.visor.api.client.events.input.ActionButtonVREvent;
import org.vmstudio.visor.api.client.player.pose.PlayerPoseType;
import org.vmstudio.visor.api.common.HandType;
import org.vmstudio.visor.api.common.addon.VisorAddon;
import org.vmstudio.visor.api.common.eventbus.listener.VREventHandler;
import org.vmstudio.visor.api.common.eventbus.listener.VREventListener;
import org.vmstudio.visor.api.common.player.VRPose;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * Grabbing with the controller. The grip normally opens Visor's hotbar; it is only claimed
 * when the hand is empty and reaching for or holding something {@link Grabbable}, or has a placeable item.
 */
public final class VisorGrab implements VisorAddon, VREventListener {
    private static final double TOUCH = 0.35;
    private static final double REACH = 3.0;
    /** A hand this close to the surface of a thing is touching it. */
    private static final double SURFACE_TOUCH = 0.15;

    /** Hands whose grip press we claimed, so their release is ours too. */
    private final Set<HandType> claimed = EnumSet.noneOf(HandType.class);
    private final Set<Grabbable> outlined = new java.util.HashSet<>();
    /** The last few positions and angles of each hand, to know how it was moving when it let go. */
    private final Map<HandType, Deque<Vec3>> trail = new EnumMap<>(HandType.class);
    private final Map<HandType, Deque<Quaternionf>> angles = new EnumMap<>(HandType.class);

    /** Hands squeezing for something still on its way, and how long they will wait for it. */
    private final Map<HandType, Integer> catching = new EnumMap<>(HandType.class);
    /* What each hand last held, to buzz when that changes. */
    private final Map<HandType, PhysicsEntity> lastHeld = new EnumMap<>(HandType.class);
    private final Map<HandType, Boolean> lastGuided = new EnumMap<>(HandType.class);
    private final Map<HandType, Integer> lastNotch = new EnumMap<>(HandType.class);
    private final Climbing climbing = new Climbing();

    /** Main hand only: how many ticks since a held object was brought into the hand to be used, or absent. */
    private final Map<HandType, Integer> swapped = new EnumMap<>(HandType.class);
    private boolean wasUsing;

    /** Hands whose grip is down right now, whether or not we claimed the press. */
    private final Set<HandType> gripDown = EnumSet.noneOf(HandType.class);

    /** The grip buttons, as the events showed them, so they can be asked whether they are really down. */
    private final Map<HandType, org.vmstudio.visor.api.client.input.action.framework.VRActionButton> gripButtons = new EnumMap<>(HandType.class);
    private static final java.lang.reflect.Field PRESSED = pressedField();

    private static java.lang.reflect.Field pressedField() {
        try {
            var field = org.vmstudio.visor.api.client.input.action.framework.VRActionButton.class.getDeclaredField("pressed");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException | RuntimeException e) {
            com.mojang.logging.LogUtils.getLogger().warn("Hands On: cannot read Visor's button state, lost releases will not be noticed: {}", e.toString());
            return null;
        }
    }

    /**
     * Sticky hands: everything here follows the grip's press and release events, so a release that never arrives (the headset
     * taken off or the Quest menu opened while squeezing, the game paused, another mod handling the event first) leaves the
     * grip down for good as far as this knows, and what is in the hand stays there. So each tick the grip is also asked
     * whether it is really down; a hand that thinks it is squeezing and is not has let go.
     */
    private void reconcileGrips(LocalPlayer player) {
        if (PRESSED == null) return;
        for (HandType type : HandType.values()) {
            var button = gripButtons.get(type);
            if (button == null || !gripDown.contains(type)) continue;
            boolean down;
            try {
                down = PRESSED.getBoolean(button);
            } catch (IllegalAccessException e) {
                return;
            }
            if (down) continue;
            Profile.note("grip " + type + " is not down but a release never came: letting go");
            gripDown.remove(type);
            catching.remove(type);
            if (claimed.remove(type) && player != null && !climbing.release(type)) {
                letGo(player, type, type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND, type == HandType.OFFHAND);
            }
        }
    }

    /** Hands whose grip has been open while the server still shows them holding something, and for how long. */
    private final Map<HandType, Integer> stuck = new EnumMap<>(HandType.class);

    /**
     * Safety net: a disc the server shows in a hand whose grip is open is let go of, whatever went wrong.
     * (Otherwise it can look held, fly off when released, and then jump back to the hand.)
     */
    private void unstick(LocalPlayer player) {
        for (HandType type : HandType.values()) {
            InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            PhysicsEntity held = PhysicsEntity.inHand(player, hand);
            boolean shut = held != null && !gripDown.contains(type) && !catching.containsKey(type)
                && Minecraft.getInstance().screen == null;
            // A claim whose release never came (a menu opened over it, say) must not keep it in the hand for good.
            boolean open = shut && (!claimed.contains(type) || stuck.getOrDefault(type, 0) >= 40);
            if (!shut) {
                stuck.remove(type);
                continue;
            }
            int ticks = stuck.merge(type, 1, Integer::sum);
            if (open && (ticks == 6 || ticks == 41)) {
                Profile.note("unstick " + type + " after " + ticks + " ticks, claimed=" + claimed.contains(type));
                claimed.remove(type);
                letGo(player, type, hand, type == HandType.OFFHAND);
                stuck.put(type, -14);
            }
        }
    }

    /**
     * Using what you hold. Pull the trigger with an object in your hand and it becomes the real item there, so the game
     * does the rest (swing, eat, place, mine); when you are done and still holding on, it becomes an object again. Let
     * go meanwhile and it is thrown like any other. Main hand only for now.
     */
    private void useHeld(LocalPlayer player) {
        var game = Minecraft.getInstance();
        boolean using = game.options.keyUse.isDown() || game.options.keyAttack.isDown() || player.isUsingItem()
            || game.gameMode != null && game.gameMode.isDestroying();
        boolean pulled = using && !wasUsing;
        wasUsing = using;
        HandType type = HandType.MAIN;
        InteractionHand hand = InteractionHand.MAIN_HAND;
        Integer age = swapped.get(type);
        if (age == null) {
            PhysicsEntity held = PhysicsEntity.inHand(player, hand);
            // With the real item already in the hand (the usual case in VR) there is nothing to swap.
            if (pulled && held != null && !held.isGuided() && !held.isFixture() && gripDown.contains(type)
                    && game.screen == null && player.getItemInHand(hand).isEmpty()) {
                send(new Grip(false, Grip.PUT_IN_HAND));
                swapped.put(type, 0);
            }
            return;
        }
        ItemStack item = player.getItemInHand(hand);
        if (!gripDown.contains(type) || age > 60 && item.isEmpty()) {
            // Let go (the release dropped it) or it never came: nothing more to do.
            swapped.remove(type);
        } else if (item.isEmpty()) {
            // Used up (eaten, placed), or still on its way: wait.
            swapped.put(type, age + 1);
            if (age > 3 && PhysicsEntity.inHand(player, hand) == null) swapped.remove(type);
        } else if (!using && age > 8 && HandsOn.canBeObject(item)) {
            send(new Grip(false, Grip.TAKE_OUT));
            swapped.remove(type);
        } else {
            swapped.put(type, age + 1);
        }
    }

    private static void buzz(HandType hand, int micros) {
        VisorAPI.client().getInputManager().triggerHapticPulseMicroSec(hand, micros);
    }

    /** Whether something is flying close enough that a squeeze now is meant for it. */
    private boolean incoming(LocalPlayer player, HandType type) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return false;
        Vec3 hand = local.getPoseData().getHand(type).getPositionVec3();
        return !player.level().getEntitiesOfClass(PhysicsEntity.class, new AABB(hand, hand).inflate(1.2),
            thing -> !thing.isHeld() && !thing.isFixture() && thing.isMoving()).isEmpty();
    }

    /** A squeeze made a moment early still takes what arrives. */
    private void catchArriving(LocalPlayer player) {
        for (HandType type : HandType.values()) {
            Integer left = catching.get(type);
            if (left == null) continue;
            var local = VisorAPI.client().getVRLocalPlayer();
            Entity item = target(player, type);
            if (local != null && local.getPoseData() != null && item != null
                && item.position().distanceTo(local.getPoseData().getHand(type).getPositionVec3()) <= TOUCH) {
                send(closing(type == HandType.OFFHAND, type, item));
                catching.remove(type);
                buzz(type, 2500);
            } else if (left <= 0) {
                catching.remove(type);
            } else {
                catching.put(type, left - 1);
            }
        }
    }

    /** Let the controller say what happened: something arrived, lined up, went further in, or went. */
    private void feel(LocalPlayer player) {
        for (HandType type : HandType.values()) {
            InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            PhysicsEntity held = PhysicsEntity.inHand(player, hand);
            PhysicsEntity before = lastHeld.get(type);
            boolean guided = held != null && held.isGuided();
            boolean wasGuided = lastGuided.getOrDefault(type, false);
            if (held != null && before == null) buzz(type, 2500);
            // It went to the other hand (taken from this one): this hand's item left with it, whichever way that came about.
            if (held == null && before != null && !before.isRemoved()
                && before.isHeldBy(player, hand == InteractionHand.MAIN_HAND ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND)) {
                HeldDiscPose.hideFor(type, 20);
            }
            // Gone while being pushed in: that is the click of it going home.
            if (held == null && wasGuided && before != null && before.isRemoved()) buzz(type, 4000);
            if (guided && !wasGuided) buzz(type, 3000);
            if (guided) {
                int notch = (int) Math.floor(held.getY() / 0.03);
                if (wasGuided && notch != lastNotch.getOrDefault(type, notch)) buzz(type, 700);
                lastNotch.put(type, notch);
            }
            if (held == null) lastHeld.remove(type);
            else lastHeld.put(type, held);
            lastGuided.put(type, guided);
        }
    }

    /** How high the controller holding this is. */
    private static Double handHeight(PlacedItem disc) {
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        if (player == null || local == null) return null;
        for (HandType type : HandType.values()) {
            InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            if (!disc.isHeldBy(player, hand)) continue;
            var poses = local.getPoseData(PlayerPoseType.RENDER);
            return poses == null ? null : poses.getHand(type).getPositionVec3().y;
        }
        return null;
    }

    static void register() {
        VisorAPI.registerAddon(new VisorGrab());
    }

    @Override
    public void onAddonLoad() {
        VisorAPI.eventBus().registerListener(this, this);
        PhysicsEntity.heldHere = VisorGrab::heldPose;
        PlacedItem.handHeight = VisorGrab::handHeight;
        PhysicsEntity.handsHere = this::hands;
        HandRay.main = VisorGrab::mainHandRay;
        VisorAPI.addonManager().getRegistries().itemPoses().registerComponent(new HeldDiscPose(this));
        NeoForge.EVENT_BUS.addListener(this::outline);
        HandsOnControls.register(this);
        NeoForge.EVENT_BUS.addListener(Radial::render);
        com.mojang.logging.LogUtils.getLogger().info("Hands On: grip grabbing registered with Visor");
    }

    @Override
    public String getAddonId() {
        return HandsOn.MODID;
    }

    @Override
    public String getModId() {
        return HandsOn.MODID;
    }

    @Override
    public Component getAddonName() {
        return Component.literal("Hands On");
    }

    @VREventHandler
    public void onButton(ActionButtonVREvent event) {
        String id = event.getActionButton().getId();
        if (HandsOnControls.handle(id, event.isPressEvent())) {
            event.setCanceled(true);
            return;
        }
        HandType hand = id.equals("hotbar_main") ? HandType.MAIN : id.equals("hotbar_offhand") ? HandType.OFFHAND : null;
        LocalPlayer player = Minecraft.getInstance().player;
        if (hand == null || player == null) return;
        // Visor's own hotbar menu on the grips is gone: the grips are only for grabbing, whatever is in the hand.
        event.setCanceled(true);
        InteractionHand mcHand = hand == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        boolean offhand = hand == HandType.OFFHAND;

        gripButtons.put(hand, event.getActionButton());
        if (event.isPressEvent()) gripDown.add(hand);
        else gripDown.remove(hand);
        Profile.note("grip " + (event.isPressEvent() ? "down " : "up ") + hand + ", in hand: "
            + player.getItemInHand(mcHand).getItem() + ", holding: " + PhysicsEntity.inHand(player, mcHand));

        if (event.isPressEvent()) {
            if (Minecraft.getInstance().screen != null) return;
            if (HandsOn.canBeObject(player.getItemInHand(mcHand))) {
                claimed.add(hand);
                event.setCanceled(true);
                send(takeOut(player, hand, offhand));
            } else if (player.getItemInHand(mcHand).isEmpty()) {
                if (PhysicsEntity.inHand(player, mcHand) == null) {
                    // A grip in a slot of the radial hotbar takes what is in it.
                    int slot = Radial.slotNear(handPoint(hand));
                    if (slot >= 0 && Radial.takeOut(player, hand, slot)) {
                        send(takeOut(player, hand, offhand));
                        claimed.add(hand);
                        event.setCanceled(true);
                        return;
                    }
                    Entity item = target(player, hand);
                    if (item != null) {
                        // Taken out of the other hand: that hand's item is gone with it, so do not draw it there while the
                        // server's word that the real item left reaches this computer.
                        HandType other = hand == HandType.MAIN ? HandType.OFFHAND : HandType.MAIN;
                        InteractionHand otherHand = hand == HandType.MAIN ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
                        if (item instanceof PhysicsEntity thing && thing.isHeldBy(player, otherHand)) HeldDiscPose.hideFor(other, 20);
                        send(closing(offhand, hand, item));
                    } else if (frameGrip(player, hand, offhand) instanceof Grip fromFrame) {
                        // An item in a frame: take it out as an object.
                        send(fromFrame);
                    } else if (topGrip(player, hand, offhand) instanceof Grip fromTop) {
                        // A lectern's book or what is in a decorated pot.
                        send(fromTop);

                    } else {
                        Vec3 box = recordAt(player, hand);
                        if (box == null) {
                            // A wall, a ledge, a ship or a handle: hold on to it.
                            if (climbing.grab(player, hand)) {
                                claimed.add(hand);
                                event.setCanceled(true);
                                return;
                            }
                            // Pressed on a wall that gave no hold: the squeeze is not for the menu either.
                            if (climbing.against(hand)) {
                                claimed.add(hand);
                                event.setCanceled(true);
                                return;
                            }
                            // Nothing in reach yet, but if something is on its way, wait for it.
                            if (!incoming(player, hand)) return;
                            catching.put(hand, 8);
                            claimed.add(hand);
                            event.setCanceled(true);
                            return;
                        }
                        send(new Grip(offhand, Grip.FROM_JUKEBOX, new Vector3f(), new Vector3f(), Optional.of(box),
                            new Quaternionf()));
                    }
                }
                claimed.add(hand);
                event.setCanceled(true);
            }
        } else if (claimed.remove(hand)) {
            catching.remove(hand);
            event.setCanceled(true);
            if (climbing.release(hand)) return;
            letGo(player, hand, mcHand, offhand);
        }
    }

    /** A grab of what hangs in an item frame the hand is at, or null if there is none. */
    private static Grip frameGrip(LocalPlayer player, HandType type, boolean offhand) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return null;
        Vec3 hand = local.getPoseData().getHand(type).getPositionVec3().add(HandCollision.offset(type));
        net.minecraft.world.entity.decoration.ItemFrame best = null;
        double bestDistance = Double.MAX_VALUE;
        for (var frame : player.level().getEntitiesOfClass(net.minecraft.world.entity.decoration.ItemFrame.class,
                new AABB(hand, hand).inflate(0.45), f -> HandsOn.canBeObject(f.getItem()))) {
            double distance = frame.getBoundingBox().getCenter().distanceTo(hand);
            if (distance < bestDistance) {
                best = frame;
                bestDistance = distance;
            }
        }
        if (best == null) return null;
        VisorFrame.Frame way = visorWay(player, type, best.getItem());
        if (way == null) return new Grip(offhand, best.getId());
        return new Grip(offhand, best.getId(), new Vector3f(), new Vector3f(), Optional.of(new Vec3(way.offset())),
            way.turn(), way.scale(), true);
    }

    /** A grab of what is in the lectern or decorated pot the hand is over, or null if there is nothing. */
    private static Grip topGrip(LocalPlayer player, HandType type, boolean offhand) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return null;
        Vec3 hand = local.getPoseData().getHand(type).getPositionVec3().add(HandCollision.offset(type));
        BlockPos pos = dev.lumaria.handson.Sockets.topSocketAt(player.level(), hand);
        if (pos == null) return null;
        // Neither a lectern's book nor a pot's contents are sent to this computer: the lectern says only whether it has a
        // book, and a pot says nothing, so the server decides what comes out.
        var state = player.level().getBlockState(pos);
        boolean lectern = state.is(net.minecraft.world.level.block.Blocks.LECTERN);
        if (lectern && !state.getValue(net.minecraft.world.level.block.LecternBlock.HAS_BOOK)) return null;
        VisorFrame.Frame way = lectern ? visorWay(player, type, new ItemStack(net.minecraft.world.item.Items.BOOK)) : null;
        if (way == null) return new Grip(offhand, Grip.FROM_TOP);
        return new Grip(offhand, Grip.FROM_TOP, new Vector3f(), new Vector3f(), Optional.of(new Vec3(way.offset())),
            way.turn(), way.scale(), true);
    }

    /** Where a hand is, controller and all, or the origin if there is no VR. */
    private static Vec3 handPoint(HandType type) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return Vec3.ZERO;
        return local.getPoseData().getHand(type).getPositionVec3().add(HandCollision.offset(type));
    }

    private static void send(Grip grip) {
        PacketDistributor.sendToServer(grip);
    }

    /** How Visor holds that item in that hand, as a packet's worth, or null for items that are held by the rim. */
    private static VisorFrame.Frame visorWay(LocalPlayer player, HandType type, ItemStack stack) {
        var kind = dev.lumaria.handson.api.ObjectShape.of(stack).kind();
        if (stack.isEmpty() || kind == dev.lumaria.handson.api.ObjectShape.Kind.DISC
            || kind == dev.lumaria.handson.api.ObjectShape.Kind.BOOK) {
            return null;
        }
        return VisorFrame.of(player, type, stack);
    }

    /** Squeezing an item in the hand: it becomes an object held exactly as Visor holds the item. */
    private static Grip takeOut(LocalPlayer player, HandType type, boolean offhand) {
        InteractionHand hand = offhand ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
        ItemStack stack = player.getItemInHand(hand);
        // What is drawn as an object is not to be seen as the item for the moment it takes to arrive.
        if (!HeldDiscPose.visorShows(stack)) HeldDiscPose.hideFor(type, 10);
        VisorFrame.Frame way = visorWay(player, type, stack);
        if (way == null) return new Grip(offhand, Grip.TAKE_OUT);
        Profile.note("take out the Visor way: scale " + way.scale() + ", offset " + way.offset());
        return new Grip(offhand, Grip.TAKE_OUT, new Vector3f(), new Vector3f(),
            Optional.of(new Vec3(way.offset())), way.turn(), way.scale(), true);
    }

    /** Opening the grip: put it away over the shoulder, else let it go as fast as the hand was. */
    private void letGo(LocalPlayer player, HandType type, InteractionHand hand, boolean offhand) {
        var local = VisorAPI.client().getVRLocalPlayer();
        PhysicsEntity held = PhysicsEntity.inHand(player, hand);
        Profile.note("let go " + type + (held != null ? " holding " + held.getType().toShortString() : " holding nothing"));
        // The real item in the hand goes a moment after the object does: do not draw it in between.
        if (held != null) HeldDiscPose.hideFor(type, 10);
        if (local == null || local.getPoseData() == null) {
            send(new Grip(offhand, Grip.LET_GO, speed(type), spin(type)));
            return;
        }
        // The pose last drawn, so it leaves from exactly where it was seen.
        if (held != null && held.isGuided()) {
            send(new Grip(offhand, Grip.LET_GO));
            return;
        }
        VRPose pose = local.getPoseData(PlayerPoseType.RENDER).getHand(type);
        Vec3 where = pose.getPositionVec3().add(HandCollision.offset(type));
        // Opened over a slot of the radial hotbar: the object goes back into it.
        if (held != null && Radial.isOpen()) {
            int slot = Radial.slotNear(where);
            // Over a free slot it goes in. Over a taken one it is just let go (a swap is a tap of the held object on the slot).
            if (slot >= 0 && player.getInventory().getItem(slot).isEmpty()) {
                send(Radial.putBack(offhand, slot));
                return;
            }
        }
        if (held != null && overShoulder(local.getPoseData().getHmd(), pose.getPositionVec3())) {
            send(new Grip(offhand, Grip.PUT_AWAY));
            return;
        }
        Quaternionf turn = pose.getRotation().getNormalizedRotation(new Quaternionf());
        HeldGrip grip = held != null ? held.heldGrip()
            : HeldGrip.byTheRim(dev.lumaria.handson.api.ObjectShape.of(player.getItemInHand(hand)));
        Vec3 at = where.add(new Vec3(turn.transform(new Vector3f(grip.offset()))));
        Quaternionf facing = turn.mul(grip.turn(), new Quaternionf());
        // Stronger arms throw harder.
        Vector3f velocity = speed(type).mul((float) dev.lumaria.handson.Stats.mine().throwScale());
        Vector3f twist = spin(type);
        send(new Grip(offhand, Grip.LET_GO, velocity, twist, Optional.of(at), facing));
        if (held != null) held.guessReleased(hand, new PhysicsEntity.Pose(at, facing), new Vec3(velocity), twist);
    }

    /** This player's hands and forearms, for the throws this screen simulates. */
    private List<DiscBody.Ball> hands(InteractionHand except) {
        var local = VisorAPI.client().getVRLocalPlayer();
        List<DiscBody.Ball> found = new ArrayList<>();
        if (local == null || local.getPoseData() == null) return found;
        for (HandType type : HandType.values()) {
            if ((type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND) == except) continue;
            VRPose pose = local.getPoseData().getHand(type);
            Vec3 at = pose.getPositionVec3().add(HandCollision.offset(type));
            Vector3f back = pose.getRotation().getNormalizedRotation(new Quaternionf())
                .transform(new Vector3f(0, 0, 0.3f));
            Vector3d fist = new Vector3d(at.x, at.y, at.z);
            Vector3d moved = new Vector3d(speed(type));
            found.add(new DiscBody.Ball(fist, 0.075, moved));
            found.add(new DiscBody.Ball(fist, new Vector3d(fist).add(back.x, back.y, back.z), 0.065, moved));
        }
        return found;
    }

    /** The jukebox with a record that the hand is at the top of, or null. */
    private Vec3 recordAt(LocalPlayer player, HandType type) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return null;
        Vec3 hand = local.getPoseData().getHand(type).getPositionVec3().add(HandCollision.offset(type));
        BlockPos pos = BlockPos.containing(hand.x, hand.y - 0.15, hand.z);
        BlockState state = player.level().getBlockState(pos);
        return state.is(Blocks.JUKEBOX) && state.getValue(JukeboxBlock.HAS_RECORD) && hand.y - pos.getY() > 0.85
            ? Vec3.atCenterOf(pos) : null;
    }

    /** Behind the head and about as high. */
    private static boolean overShoulder(VRPose head, Vec3 hand) {
        Vec3 ahead = head.getDirectionVec3().multiply(1, 0, 1).normalize();
        Vec3 from = hand.subtract(head.getPositionVec3());
        return from.dot(ahead) < -0.03 && from.y > -0.3 && from.length() < 0.6;
    }

    /** The main hand's position and pointing direction while in VR, else null. */
    private static Vec3[] mainHandRay() {
        var local = VisorAPI.client().getVRLocalPlayer();
        VRStateMode state = VisorAPI.clientState().stateMode();
        if (local == null || local.getPoseData() == null || (state != VRStateMode.ACTIVE && state != VRStateMode.FOCUSED)) {
            return null;
        }
        VRPose pose = local.getPoseData().getHand(HandType.MAIN);
        return new Vec3[] {pose.getPositionVec3(), pose.getDirectionVec3().normalize()};
    }

    /** Where something this player holds is, pinned to the hand with no delay. */
    private static PhysicsEntity.Pose heldPose(PhysicsEntity thing, boolean forDrawing) {
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        if (player == null || local == null) return null;
        for (HandType type : HandType.values()) {
            InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
            if (!thing.isHeldBy(player, hand) || thing.isGuided()) continue;
            var poses = local.getPoseData(forDrawing ? PlayerPoseType.RENDER : PlayerPoseType.TICK);
            if (poses == null) return null;
            VRPose pose = poses.getHand(type);
            Quaternionf turn = pose.getRotation().getNormalizedRotation(new Quaternionf());
            HeldGrip grip = thing.heldGrip();
            Vec3 at = pose.getPositionVec3().add(HandCollision.offset(type))
                .add(new Vec3(turn.transform(new Vector3f(grip.offset()))));
            return new PhysicsEntity.Pose(at, turn.mul(grip.turn(), new Quaternionf()));
        }
        return forDrawing ? heldByAnother(thing) : null;
    }

    /**
     * Someone else's held object, drawn from their hand as this screen draws it, so it moves with the hand every
     * frame instead of in the server's twenty steps a second. Null when their pose is not known here.
     */
    private static PhysicsEntity.Pose heldByAnother(PhysicsEntity thing) {
        if (thing.holderId() == -1 || thing.isGuided()) return null;
        Entity holder = thing.level().getEntity(thing.holderId());
        if (!(holder instanceof net.minecraft.client.player.RemotePlayer other)) return null;
        var vr = VisorAPI.client().getVRPlayer(other.getUUID());
        if (vr == null) return null;
        var poses = vr.getPoseData(PlayerPoseType.RENDER);
        if (poses == null) return null;
        VRPose pose = poses.getHand(thing.heldInOffhand() ? HandType.OFFHAND : HandType.MAIN);
        Quaternionf turn = pose.getRotation().getNormalizedRotation(new Quaternionf());
        HeldGrip grip = thing.heldGrip();
        Vec3 at = pose.getPositionVec3().add(new Vec3(turn.transform(new Vector3f(grip.offset()))));
        // A pose that is nowhere near where the server has it is not to be trusted.
        if (at.distanceToSqr(thing.position()) > 4) return null;
        return new PhysicsEntity.Pose(at, turn.mul(grip.turn(), new Quaternionf()));
    }

    /** Within this of its surface, a hand takes it where it is instead of by the usual grip. */
    private static final double IN_HAND = 0.25;

    /** Within this of the place Visor has the hand on an item, a grab takes it that way. */
    private static final double GRIP_POINT = 0.15;

    /**
     * The grab. Touching it takes it where it is touched, the grip exactly as it looks. Close to the place Visor has the
     * hand on it, or from too far to touch (it is pulled in), it is taken the way Visor holds that item.
     */
    private Grip closing(boolean offhand, HandType type, Entity item) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null || !(item instanceof PhysicsEntity thing)) {
            return new Grip(offhand, item.getId());
        }
        VRPose pose = local.getPoseData().getHand(type);
        Vec3 hand = pose.getPositionVec3().add(HandCollision.offset(type));
        Vec3 touched = thing.nearestPoint(hand, 1f);
        ItemStack stack = item instanceof PlacedItem placed ? placed.getItem() : ItemStack.EMPTY;
        VisorFrame.Frame way = visorWay(Minecraft.getInstance().player, type, stack);
        if (touched.distanceTo(hand) > IN_HAND) {
            return way == null ? new Grip(offhand, item.getId()) : new Grip(offhand, item.getId(), new Vector3f(),
                new Vector3f(), Optional.of(new Vec3(way.offset())), way.turn(), way.scale(), true);
        }
        if (way != null) {
            // Where on the object the hand is in Visor's hold, in the world now.
            Vector3f inObject = new Quaternionf(way.turn()).conjugate().transform(new Vector3f(way.offset()).negate());
            Vec3 point = thing.position().add(new Vec3(thing.getOrientation(1f).transform(inObject)));
            if (point.distanceTo(hand) <= GRIP_POINT) {
                return new Grip(offhand, item.getId(), new Vector3f(), new Vector3f(),
                    Optional.of(new Vec3(way.offset())), way.turn(), way.scale(), true);
            }
        }
        Vec3 middle = thing.position().subtract(touched);
        HeldGrip grip = HeldGrip.from(middle.toVector3f(), thing.getOrientation(1f),
            pose.getRotation().getNormalizedRotation(new Quaternionf()));
        return new Grip(offhand, item.getId(), new Vector3f(), new Vector3f(),
            Optional.of(new Vec3(grip.offset())), grip.turn(), way == null ? 0f : way.scale());
    }

    private Vector3f speed(HandType hand) {
        Deque<Vec3> points = trail.get(hand);
        if (points == null || points.size() < 2) return new Vector3f();
        return points.getLast().subtract(points.getFirst()).scale(1.0 / (points.size() - 1)).toVector3f();
    }

    private Vector3f spin(HandType hand) {
        Deque<Quaternionf> turns = angles.get(hand);
        if (turns == null || turns.size() < 2) return new Vector3f();
        Quaternionf change = new Quaternionf(turns.getLast()).mul(new Quaternionf(turns.getFirst()).conjugate());
        if (change.w < 0) change.set(-change.x, -change.y, -change.z, -change.w);
        Vector3f axis = new Vector3f(change.x, change.y, change.z);
        float length = axis.length();
        if (length < 1.0e-4f) return new Vector3f();
        float angle = 2f * (float) Math.atan2(length, change.w);
        return axis.mul(angle / length / (turns.size() - 1));
    }

    /** What a hand would grab: something it is touching, else what it points at. */
    private Entity target(LocalPlayer player, HandType type) {
        var local = VisorAPI.client().getVRLocalPlayer();
        if (local == null || local.getPoseData() == null) return null;
        VRPose pose = local.getPoseData().getHand(type);
        Vec3 from = pose.getPositionVec3().add(HandCollision.offset(type));
        Vec3 aim = pose.getDirectionVec3().normalize();
        InteractionHand hand = type == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND;
        Entity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity item : player.level().getEntities(player, new AABB(from, from).inflate(REACH),
                entity -> entity instanceof Grabbable grabbable && grabbable.canGrab(player, hand))) {
            Vec3 to = item.getBoundingBox().getCenter().subtract(from);
            double distance = to.length();
            // A long thing is touched anywhere along it, not only near its middle.
            if (item instanceof PhysicsEntity longThing && !longThing.isHeld()) {
                double surface = longThing.nearestPoint(from, 1f).distanceTo(from);
                if (surface <= SURFACE_TOUCH) distance = Math.min(distance, TOUCH);
            }
            double score;
            if (distance <= TOUCH) {
                score = distance;
            } else if (item instanceof PhysicsEntity thing && thing.isHeld()) {
                // Take it from the other hand by reaching for it, never by pointing.
                continue;
            } else {
                double along = to.dot(aim);
                double off = to.subtract(aim.scale(along)).length();
                if (along <= 0 || distance > REACH || off > 0.1 + along * 0.1) continue;
                // Pointing is not seeing through walls or floors: nothing in a hole below is meant.
                Vec3 middle = item.getBoundingBox().getCenter();
                if (player.level().clip(new net.minecraft.world.level.ClipContext(from, middle,
                    net.minecraft.world.level.ClipContext.Block.COLLIDER, net.minecraft.world.level.ClipContext.Fluid.NONE,
                    player)).getType() != net.minecraft.world.phys.HitResult.Type.MISS) continue;
                score = 10 + off / along;
            }
            if (score < bestScore) {
                best = item;
                bestScore = score;
            }
        }
        return best;
    }

    private void outline(ClientTickEvent.Post tick) {
        long t = Profile.start();
        try {
            outlineWork(tick);
        } finally {
            Profile.end("grab.tick", t);
        }
    }

    private void outlineWork(ClientTickEvent.Post tick) {
        outlined.forEach(item -> item.setHighlighted(false));
        outlined.clear();
        LocalPlayer player = Minecraft.getInstance().player;
        var local = VisorAPI.client().getVRLocalPlayer();
        VRStateMode state = VisorAPI.clientState().stateMode();
        // Even while the headset is not active: a grip let go of meanwhile has no event.
        reconcileGrips(player);
        if (player == null || local == null || local.getPoseData() == null
            || (state != VRStateMode.ACTIVE && state != VRStateMode.FOCUSED)) {
            trail.clear();
            angles.clear();
            return;
        }
        catchArriving(player);
        HandsOnControls.tick(player);
        useHeld(player);
        unstick(player);
        feel(player);
        for (HandType type : HandType.values()) {
            Deque<Vec3> points = trail.computeIfAbsent(type, key -> new ArrayDeque<>());
            points.addLast(local.getPoseData().getHand(type).getPositionVec3());
            if (points.size() > 3) points.removeFirst();
            Deque<Quaternionf> turns = angles.computeIfAbsent(type, key -> new ArrayDeque<>());
            turns.addLast(local.getPoseData().getHand(type).getRotation().getNormalizedRotation(new Quaternionf()));
            if (turns.size() > 4) turns.removeFirst();
            Entity pointed = target(player, type);
            if (pointed instanceof Grabbable item && !(pointed instanceof PhysicsEntity thing && thing.isHeld())) {
                item.setHighlighted(true);
                outlined.add(item);
            }
        }
    }
}
