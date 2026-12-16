package dev.lumaria.handson.client;

import dev.lumaria.handson.HandsOn;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;

@Mod(value = HandsOn.MODID, dist = Dist.CLIENT)
public class VisorClientEntry {
    public VisorClientEntry() {
        if (ModList.get().isLoaded("visor")) VisorGrab.register();
    }
}
