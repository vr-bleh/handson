package dev.lumaria.handson.client;

import dev.lumaria.handson.HandsConfig;
import java.util.List;
import java.util.Map;
import me.phoenixra.atumvr.api.input.action.VRActionIdentifier;
import me.phoenixra.atumvr.api.input.profile.VRInteractionProfileType;
import me.phoenixra.atumvr.api.input.profile.types.OculusTouchProfile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import org.vmstudio.visor.api.VisorAPI;
import org.vmstudio.visor.api.client.gui.settings.VRSettingsPreset;
import org.vmstudio.visor.api.client.input.InputHelper;
import org.vmstudio.visor.api.client.input.action.ActionBinding;
import org.vmstudio.visor.api.client.input.action.VRAction;
import org.vmstudio.visor.api.client.input.action.VRActionSet;
import org.vmstudio.visor.api.client.input.action.framework.VRActionButton;
import org.vmstudio.visor.api.common.addon.VisorAddon;

/**
 * Hands On's own controls, on top of Visor's: a preset that sets the buttons the way this pack wants them (it shows in
 * Visor's presets menu, and is applied once by itself), its own actions (the left menu button opens the inventory),
 * and the two hands staying on the two end slots of the hotbar.
 */
final class HandsOnControls {
    private HandsOnControls() {}

    /** The right hand is held on the last hotbar slot, the left on the first. */
    private static final int RIGHT_SLOT = 8, LEFT_SLOT = 0;

    static void register(VisorAddon addon) {
        var registries = VisorAPI.addonManager().getRegistries();
        try {
            if (HandsConfig.ownActions) registries.actionSets().registerComponent(new Actions(addon));
            registries.settingsPresets().registerComponent(new Layout(addon));
        } catch (RuntimeException e) {
            com.mojang.logging.LogUtils.getLogger().warn("Hands On: could not add its controls to Visor: {}", e.toString());
        }
    }

    /** Called every client tick while in VR: the first time, apply the layout; always, keep the hands on their slots. */
    static void tick(LocalPlayer player) {
        if (HandsConfig.autoLayout && HandsConfig.layoutVersion < HandsConfig.LAYOUT) {
            if (applyLayout()) HandsConfig.markLayoutApplied();
        }
        keepHandsOnTheirSlots(player);
    }

    private static void keepHandsOnTheirSlots(LocalPlayer player) {
        var game = Minecraft.getInstance();
        if (!HandsConfig.fixedHandSlots || game.screen != null || game.getConnection() == null) return;
        var inventory = player.getInventory();
        if (inventory.selected != RIGHT_SLOT) {
            inventory.selected = RIGHT_SLOT;
            game.getConnection().send(new ServerboundSetCarriedItemPacket(RIGHT_SLOT));
        }
        var vr = VisorAPI.client().getVRLocalPlayer();
        if (vr != null && vr.getOffhandSlot() != LEFT_SLOT) vr.setOffhandSlot(LEFT_SLOT);
    }

    // ---- the layout -----------------------------------------------------------------------------------------------

    private static final VRInteractionProfileType TOUCH = VRInteractionProfileType.OCULUS_TOUCH;
    private static final VRActionIdentifier NONE = ActionBinding.ID_EMPTY;

    private static void bind(VRActionSet set, String action, VRActionIdentifier rightHanded, VRActionIdentifier leftHanded) {
        VRAction found = set.getAction(action);
        if (found != null) found.setBinding(TOUCH, new ActionBinding(rightHanded, leftHanded));
    }

    /**
     * Quest controllers, right-handed (left-handed gets the mirror): move on the left stick (how hard it is pushed is the speed), X crouches, A jumps, B and Y place and use with either hand, the grips interact with
     * everything physical, the triggers stay as they were. The right stick is the radial hotbar (turning is gone), the left
     * menu button opens the inventory. Pause is on the left stick click until it has a button of its own.
     */
    static boolean applyLayout() {
        var sets = VisorAPI.addonManager().getRegistries().actionSets();
        VRActionSet game = sets.getComponent("game");
        if (game == null || game.getAction("jump") == null) return false;
        bind(game, "movement", OculusTouchProfile.VEC2_THUMBSTICK_LEFT, OculusTouchProfile.VEC2_THUMBSTICK_RIGHT);
        bind(game, "rotate", NONE, NONE);
        bind(game, "jump", OculusTouchProfile.BUTTON_A, OculusTouchProfile.BUTTON_X);
        bind(game, "shift", OculusTouchProfile.BUTTON_X, OculusTouchProfile.BUTTON_A);
        // How hard the left stick is pushed decides how fast you go, so there is no sprint button.
        bind(game, "sprint", NONE, NONE);
        bind(game, "mouse_right_main", OculusTouchProfile.BUTTON_B, OculusTouchProfile.BUTTON_Y);
        bind(game, "mouse_right_offhand", OculusTouchProfile.BUTTON_Y, OculusTouchProfile.BUTTON_B);
        // The other VR inventory mod in the pack opens its hotbar on the same click as the radial hotbar.
        VRActionSet other = sets.getComponent("vr_inventory");
        if (other != null) {
            bind(other, "vr_inventory_hotbar", NONE, NONE);
            other.save();
        }
        bind(game, "mouse_middle_main", NONE, NONE);
        bind(game, "mouse_middle_offhand", NONE, NONE);
        bind(game, "mouse_scroll_main", NONE, NONE);
        bind(game, "mouse_scroll_offhand", NONE, NONE);
        // Pause is on the left stick click until it has a button of its own; the right stick is the radial hotbar.
        bind(game, "menu", OculusTouchProfile.BUTTON_THUMBSTICK_LEFT, OculusTouchProfile.BUTTON_THUMBSTICK_RIGHT);
        game.save();
        var options = Minecraft.getInstance().options;
        options.toggleSprint().set(false);
        options.save();

        com.mojang.logging.LogUtils.getLogger().info("Hands On: controller layout applied");
        return true;
    }

    /** The preset in Visor's presets menu. */
    private static final class Layout extends VRSettingsPreset {
        Layout(VisorAddon owner) {
            super(owner);
        }

        @Override
        public void apply() {
            applyLayout();
        }

        @Override
        public String getId() {
            return "handson_layout";
        }

        @Override
        public Component getName() {
            return Component.literal("Hands On layout");
        }

        @Override
        public Component getDescription() {
            return Component.literal("Move on the left stick, crouch X, jump A, place and use on B and Y, grips for everything"
                + " physical, left menu button for the inventory, right stick free.");
        }
    }

    // ---- the actions ------------------------------------------------------------------------------------------------

    private static final class Actions extends VRActionSet {
        Actions(VisorAddon owner) {
            super(owner);
        }

        @Override
        protected List<VRAction> loadActions() {
            return List.of(new Inventory(this), new RadialClick(this), new RadialStick(this));
        }

        @Override
        public Map<VRInteractionProfileType, Boolean> getDefaultKeyModifiersActive() {
            return Map.of();
        }

        @Override
        public boolean canActivate() {
            return Minecraft.getInstance().level != null;
        }

        @Override
        public String getId() {
            return "handson";
        }

        @Override
        public Component getName() {
            return Component.literal("Hands On actions");
        }

        @Override
        public Component getTooltip() {
            return Component.literal("Active in a world");
        }
    }

    /** The right stick's click: opens the radial hotbar, and chooses in it. */
    private static final class RadialClick extends VRActionButton {
        RadialClick(VRActionSet set) {
            super(set, "handson_radial");
            defaultBindings.put(TOUCH, new ActionBinding(OculusTouchProfile.BUTTON_THUMBSTICK_RIGHT, OculusTouchProfile.BUTTON_THUMBSTICK_LEFT));
        }

        @Override
        public Map<VRInteractionProfileType, ActionBinding> getDefaultBindings() {
            return defaultBindings;
        }

        @Override
        protected void onPress() {
            Radial.clicked();
        }

        @Override
        protected void onRelease() {}

        @Override
        public Component getName() {
            return Component.literal("Radial hotbar");
        }
    }

    /** The right stick's push, for choosing in the radial hotbar. */
    private static final class RadialStick extends org.vmstudio.visor.api.client.input.action.framework.VRActionVec2 {
        RadialStick(VRActionSet set) {
            super(set, "handson_radial_stick");
            defaultBindings.put(TOUCH, new ActionBinding(OculusTouchProfile.VEC2_THUMBSTICK_RIGHT, OculusTouchProfile.VEC2_THUMBSTICK_LEFT));
        }

        @Override
        public Map<VRInteractionProfileType, ActionBinding> getDefaultBindings() {
            return defaultBindings;
        }

        @Override
        protected void onStateChanged(org.joml.Vector2f state) {
            Radial.stick(state);
        }

        @Override
        public Component getName() {
            return Component.literal("Radial hotbar (push)");
        }
    }

    /** The left menu button: the inventory, as the game's own key would. */
    private static final class Inventory extends VRActionButton {
        Inventory(VRActionSet set) {
            super(set, "handson_inventory");
            defaultBindings.put(TOUCH, new ActionBinding(OculusTouchProfile.BUTTON_MENU, NONE));
        }

        @Override
        public Map<VRInteractionProfileType, ActionBinding> getDefaultBindings() {
            return defaultBindings;
        }

        @Override
        protected void onPress() {
            InputHelper.pressKey(Minecraft.getInstance().options.keyInventory.getKey().getValue());
        }

        @Override
        protected void onRelease() {
            InputHelper.releaseKey(Minecraft.getInstance().options.keyInventory.getKey().getValue());
        }

        @Override
        public Component getName() {
            return Component.literal("Inventory");
        }
    }
}
