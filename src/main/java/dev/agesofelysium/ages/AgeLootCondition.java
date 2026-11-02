package dev.agesofelysium.ages;

import com.mojang.logging.LogUtils;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.loot.LootContext;
import net.minecraft.world.level.storage.loot.predicates.LootItemCondition;
import net.minecraft.world.level.storage.loot.predicates.LootItemConditionType;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import org.slf4j.Logger;

/**
 * Loot condition that passes depending on the world's current age.
 * All configured fields must match: {@code min_age} (from this age on), {@code max_age} (up to this age)
 * and {@code ages} (only these ages). Unknown age IDs never match.
 */
public record AgeLootCondition(Optional<String> minAge, Optional<String> maxAge, List<String> ages)
    implements LootItemCondition {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<String> WARNED_IDS = ConcurrentHashMap.newKeySet();

    public static final DeferredRegister<LootItemConditionType> CONDITION_TYPES =
        DeferredRegister.create(Registries.LOOT_CONDITION_TYPE, AgesMod.MOD_ID);

    public static final MapCodec<AgeLootCondition> CODEC = RecordCodecBuilder.<AgeLootCondition>mapCodec(instance -> instance.group(
        Codec.STRING.optionalFieldOf("min_age").forGetter(AgeLootCondition::minAge),
        Codec.STRING.optionalFieldOf("max_age").forGetter(AgeLootCondition::maxAge),
        Codec.STRING.listOf().optionalFieldOf("ages", List.of()).forGetter(AgeLootCondition::ages)
    ).apply(instance, AgeLootCondition::new)).flatXmap(
        condition -> condition.minAge.isEmpty() && condition.maxAge.isEmpty() && condition.ages.isEmpty()
            ? DataResult.error(() -> "agesofelysium:age needs at least one of min_age, max_age or ages")
            : DataResult.success(condition),
        DataResult::success
    );

    public static final DeferredHolder<LootItemConditionType, LootItemConditionType> TYPE =
        CONDITION_TYPES.register("age", () -> new LootItemConditionType(CODEC));

    @Override
    public LootItemConditionType getType() {
        return TYPE.get();
    }

    @Override
    public boolean test(LootContext context) {
        MinecraftServer server = context.getLevel().getServer();
        String current = AgeSavedData.get(server).getCurrentAgeId();
        if (minAge.isPresent() && !isKnownAndAtLeast(current, minAge.get())) {
            return false;
        }
        if (maxAge.isPresent() && !isKnownAndAtLeast(maxAge.get(), current)) {
            return false;
        }
        if (!ages.isEmpty()) {
            ages.forEach(AgeLootCondition::warnIfUnknown);
            return ages.contains(current);
        }
        return true;
    }

    private static boolean isKnownAndAtLeast(String currentAgeId, String requiredAgeId) {
        warnIfUnknown(requiredAgeId);
        return AgeCatalog.isAtLeast(currentAgeId, requiredAgeId);
    }

    private static void warnIfUnknown(String ageId) {
        if (!AgeCatalog.isKnown(ageId) && WARNED_IDS.add(ageId)) {
            LOGGER.warn("Loot condition references unknown age '{}'; it will never match", ageId);
        }
    }
}
