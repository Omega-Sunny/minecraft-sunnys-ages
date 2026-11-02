package dev.agesofelysium.ages;

import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import noobanidus.mods.lootr.common.api.data.ILootrInfoProvider;
import noobanidus.mods.lootr.common.entity.LootrChestMinecartEntity;
import snownee.jade.api.Accessor;
import snownee.jade.api.IWailaCommonRegistration;
import snownee.jade.api.view.IServerExtensionProvider;
import snownee.jade.api.view.ViewGroup;

/**
 * Hides Jade's item preview for Lootr containers. JadeAddons rolls loot for the viewer once they have
 * opened a container, so after an age reset merely looking at it would spoil the new loot.
 */
final class LootrJadeCompat implements IServerExtensionProvider<ItemStack> {
    private static final ResourceLocation UID = ResourceLocation.fromNamespaceAndPath(AgesMod.MOD_ID, "lootr_item_preview");
    private static final LootrJadeCompat INSTANCE = new LootrJadeCompat();

    private LootrJadeCompat() {
    }

    static void register(IWailaCommonRegistration registration) {
        registration.registerItemStorage(INSTANCE, RandomizableContainerBlockEntity.class);
        registration.registerItemStorage(INSTANCE, LootrChestMinecartEntity.class);
    }

    @Override
    public ResourceLocation getUid() {
        return UID;
    }

    /** Runs before JadeAddons' provider; a non-null empty list stops lower-priority providers. */
    @Override
    public int getDefaultPriority() {
        return -5000;
    }

    @Override
    public List<ViewGroup<ItemStack>> getGroups(Accessor<?> accessor) {
        return accessor.getTarget() instanceof ILootrInfoProvider ? List.of() : null;
    }
}
