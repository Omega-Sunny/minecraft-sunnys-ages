package dev.agesofelysium.ages;

import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import it.unimi.dsi.fastutil.objects.ObjectArrayList;
import java.util.function.Supplier;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.storage.loot.LootContext;
import net.neoforged.neoforge.common.loot.IGlobalLootModifier;
import net.neoforged.neoforge.common.loot.LootModifier;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NeoForgeRegistries;

/** Removes age-locked items from all subsequently generated loot. */
public final class AgeItemUnlockLootModifier extends LootModifier {
    public static final DeferredRegister<MapCodec<? extends IGlobalLootModifier>> GLOBAL_LOOT_MODIFIERS =
        DeferredRegister.create(NeoForgeRegistries.Keys.GLOBAL_LOOT_MODIFIER_SERIALIZERS, AgesMod.MOD_ID);

    public static final MapCodec<AgeItemUnlockLootModifier> CODEC = RecordCodecBuilder.mapCodec(instance ->
        LootModifier.codecStart(instance).apply(instance, AgeItemUnlockLootModifier::new)
    );

    public static final Supplier<MapCodec<AgeItemUnlockLootModifier>> TYPE =
        GLOBAL_LOOT_MODIFIERS.register("age_item_unlock", () -> CODEC);

    private AgeItemUnlockLootModifier(net.minecraft.world.level.storage.loot.predicates.LootItemCondition[] conditions) {
        super(conditions);
    }

    @Override
    protected ObjectArrayList<ItemStack> doApply(ObjectArrayList<ItemStack> generatedLoot, LootContext context) {
        MinecraftServer server = context.getLevel().getServer();
        if (server == null) {
            return generatedLoot;
        }

        String currentAgeId = AgeSavedData.get(server).getCurrentAgeId();
        generatedLoot.removeIf(stack -> !stack.isEmpty()
            && !AgeCatalog.isItemUnlocked(BuiltInRegistries.ITEM.getKey(stack.getItem()), currentAgeId));
        return generatedLoot;
    }

    @Override
    public MapCodec<? extends IGlobalLootModifier> codec() {
        return TYPE.get();
    }
}