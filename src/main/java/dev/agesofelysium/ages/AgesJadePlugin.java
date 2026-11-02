package dev.agesofelysium.ages;

import net.neoforged.fml.ModList;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.IWailaPlugin;
import snownee.jade.api.WailaPlugin;

/** Jade plugin discovered by Jade itself; it is never loaded when Jade is absent. */
@WailaPlugin
public class AgesJadePlugin implements IWailaPlugin {
    @Override
    public void register(IWailaCommonRegistration registration) {
        if (ModList.get().isLoaded("lootr")) {
            LootrJadeCompat.register(registration);
        }
    }
}
