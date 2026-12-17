package dev.lumaria.handson.client;

import net.minecraft.world.InteractionHand;
import dev.lumaria.handson.api.PhysicsEntity;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.lumaria.handson.HandsOn;
import dev.lumaria.handson.api.HeldGrip;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix4f;
import org.vmstudio.visor.api.client.render.decoration.hand.VRHandItemPose;
import org.vmstudio.visor.api.client.settings.VRClientSettings;
import org.vmstudio.visor.api.common.HandType;
import org.vmstudio.visor.api.common.addon.VisorAddon;
import org.vmstudio.visor.api.common.addon.component.ComponentPriority;

/**
 * Draws a held placeable item the same size as one lying in the world, where the hand took
 * hold of it, in place of Visor's small third-person item.
 */
final class HeldDiscPose extends VRHandItemPose {
    HeldDiscPose(VisorAddon owner) {
        super(owner);
    }

    @Override
    public String getId() {
        return HandsOn.MODID + "_held_disc";
    }

    @Override
    public ComponentPriority getPriority() {
        return ComponentPriority.HIGHEST;
    }

    /** Until this game tick the item in that hand stays hidden: the object was just let go, the item is about to follow. */
    private static final java.util.Map<HandType, Long> HIDDEN_UNTIL = new java.util.EnumMap<>(HandType.class);

    /** The object in this hand has just left it: keep the real item out of sight until the server takes it too. */
    static void hideFor(HandType hand, int ticks) {
        var level = Minecraft.getInstance().level;
        if (level != null) HIDDEN_UNTIL.put(hand, level.getGameTime() + ticks);
    }

    private static boolean justLetGo(HandType hand, ItemStack stack) {
        var level = Minecraft.getInstance().level;
        Long until = HIDDEN_UNTIL.get(hand);
        if (until == null || level == null) return false;
        if (stack.isEmpty() || level.getGameTime() > until) {
            HIDDEN_UNTIL.remove(hand);
            return false;
        }
        return true;
    }

    /** Tools, bows and food are the kinds Visor draws well itself, from the real item that is in the hand. */
    static boolean visorShows(ItemStack stack) {
        return !stack.isEmpty() && (dev.lumaria.handson.api.ObjectShape.of(stack).kind() == dev.lumaria.handson.api.ObjectShape.Kind.TOOL
            || stack.has(net.minecraft.core.component.DataComponents.FOOD));
    }

    /**
     * Whether Visor draws the real item for this held object: when it is held exactly the way Visor holds that item
     * (taken from the hotbar, pulled in, or grabbed at the grip point) the two look the same, and Visor's own drawing
     * brings the nocked arrow and the crosshair. Held anywhere else, the object is drawn where the hand has it.
     */
    private static boolean visorDraws(PhysicsEntity held, ItemStack stack) {
        return held instanceof dev.lumaria.handson.PlacedItem placed && placed.isAtVisorGrip() && visorShows(stack);
    }

    /** Whether this computer's player holds that object in a hand where Visor draws the real item instead. */
    static boolean realItemShownFor(PhysicsEntity thing) {
        var player = Minecraft.getInstance().player;
        if (player == null) return false;
        for (InteractionHand hand : InteractionHand.values()) {
            if (thing.isHeldBy(player, hand)) return visorDraws(thing, player.getItemInHand(hand));
        }
        return false;
    }

    @Override
    public boolean canApplyPose(AbstractClientPlayer player, HandType hand, ItemStack stack) {
        if (!HandsOn.canBeObject(stack)) return false;
        PhysicsEntity held = PhysicsEntity.inHand(player, hand == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND);
        // An object in the hand: either Visor draws the item (as it would hold it) or this hides it and the object shows.
        if (held != null) return !visorDraws(held, stack);
        if (justLetGo(hand, stack)) return true;
        // Not held as an object: discs are drawn as they lie in the world, everything else as Visor always did.
        return dev.lumaria.handson.api.ObjectShape.of(stack).kind() == dev.lumaria.handson.api.ObjectShape.Kind.DISC;
    }

    /** Whether what this hand holds is drawn as an object, so the item in it must not be drawn as well. */
    private static boolean heldAsObject(AbstractClientPlayer player, HandType hand) {
        return PhysicsEntity.inHand(player, hand == HandType.MAIN ? InteractionHand.MAIN_HAND : InteractionHand.OFF_HAND) != null;
    }

    @Override
    public void applyPose(PoseStack pose, AbstractClientPlayer player, HandType hand, ItemStack stack,
                          float equip, float partialTick) {
        // The real item stays in the hand while the object is held; only the object is shown.
        if (heldAsObject(player, hand) || justLetGo(hand, stack)) {
            pose.scale(0f, 0f, 0f);
            return;
        }
        boolean left = (hand == HandType.MAIN) == (player.getMainArm() == HumanoidArm.LEFT);

        // Undo what Visor 0.6.1 did to get from the controller to its item position
        // (VRHandRenderer.renderWorldArmWithItem), so we start from the controller itself.
        float arms = VRClientSettings.getPlayerModelArmsScale();
        PoseStack visor = new PoseStack();
        visor.scale(0.9375f, 0.9375f, 0.9375f);
        visor.mulPose(Axis.XP.rotationDegrees(-90));
        visor.mulPose(Axis.YP.rotationDegrees(180));
        visor.scale(arms, 1f, arms);
        visor.translate(0f, 0.65f, 0f);
        visor.scale(1f, arms, 1f);
        visor.translate(0f, -0.65f, 0f);
        visor.mulPose(Axis.XP.rotationDegrees(-90));
        visor.mulPose(Axis.YP.rotationDegrees(180));
        visor.translate(0f, 0.125f, 0.625f);
        pose.mulPose(visor.last().pose().invert(new Matrix4f()));

        // Where it was grabbed, or by the rim.
        var shape = dev.lumaria.handson.api.ObjectShape.of(stack);
        HeldGrip grip = stack.getOrDefault(HandsOn.GRIP.get(), HeldGrip.byTheRim(shape));
        pose.translate(grip.offset().x, grip.offset().y, grip.offset().z);
        pose.mulPose(grip.turn());
        pose.scale(shape.size(), shape.size(), shape.size());
        pose.translate(-shape.shift(), 0f, 0f);
        pose.mulPose(Axis.YP.rotationDegrees(180));

        // Cancel the third-person display setting that Visor draws the item with next.
        PoseStack display = new PoseStack();
        Minecraft.getInstance().getItemRenderer().getModel(stack, player.level(), player, player.getId())
            .getTransforms()
            .getTransform(left ? ItemDisplayContext.THIRD_PERSON_LEFT_HAND : ItemDisplayContext.THIRD_PERSON_RIGHT_HAND)
            .apply(left, display);
        pose.mulPose(display.last().pose().invert(new Matrix4f()));
    }
}
