package dev.agesofelysium.ages;

import com.google.gson.JsonElement;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.Gson;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.SimpleJsonResourceReloadListener;
import net.minecraft.util.GsonHelper;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.jetbrains.annotations.Nullable;
import com.mojang.logging.LogUtils;

public final class AgeCatalog {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static volatile Snapshot current = Snapshot.empty();

    /** Prevents instances; catalog state is shared and replaced as one immutable snapshot. */
    private AgeCatalog() {
    }

    /** Returns the catalog's ages in progression order. */
    public static List<Age> getAges() {
        return current.ages();
    }

    /** Returns the lowest-order age as the default, or empty before a valid catalog is loaded. */
    public static Optional<String> getDefaultAgeId() {
        return current.ages().stream().findFirst().map(Age::id);
    }

    /** Looks up an age by its stable ID. */
    public static Optional<Age> get(String id) {
        return Optional.ofNullable(current.byId().get(id));
    }

    /** Resolves an old display-name save value to its stable ID, ignoring case. */
    public static Optional<String> findIdByDisplayName(String name) {
        return Optional.ofNullable(current.idByDisplayName().get(name.toLowerCase(Locale.ROOT)));
    }

    /** Checks whether the currently loaded catalog contains the supplied age ID. */
    public static boolean isKnown(String id) {
        return current.byId().containsKey(id);
    }

    /** Compares two ages by configured order; unknown IDs never count as unlocked. */
    public static boolean isAtLeast(String currentAgeId, String requiredAgeId) {
        Age currentAge = current.byId().get(currentAgeId);
        Age requiredAge = current.byId().get(requiredAgeId);
        return currentAge != null && requiredAge != null && currentAge.order() >= requiredAge.order();
    }

    /** Treats unconfigured mod namespaces as unlocked and checks configured ones by age order. */
    public static boolean isModUnlocked(String modId, String currentAgeId) {
        String unlockAgeId = current.modUnlockAge().get(modId);
        return unlockAgeId == null || isAtLeast(currentAgeId, unlockAgeId);
    }

    /** Applies exact entity allow-lists before falling back to namespace spawn windows. */
    public static boolean isWildSpawnAllowed(ResourceLocation entityId, String currentAgeId) {
        if (current.wildSpawnEntityNamespaces().contains(entityId.getNamespace())) {
            Set<String> entityAllowedAges = current.wildSpawnEntityAges().get(entityId);
            return entityAllowedAges != null && entityAllowedAges.contains(currentAgeId);
        }
        Set<String> allowedAges = current.wildSpawnAges().get(entityId.getNamespace());
        return allowedAges == null || allowedAges.contains(currentAgeId);
    }

    /** Checks whether a recipe ID is available at the world's current age. */
    public static boolean isRecipeUnlocked(ResourceLocation recipeId, String currentAgeId) {
        String unlockAgeId = current.recipeUnlockAge().get(recipeId);
        if (unlockAgeId != null) {
            return isAtLeast(currentAgeId, unlockAgeId);
        }
        return isModUnlocked(recipeId.getNamespace(), currentAgeId);
    }

    /** Checks whether a structure is available to normal and retro world generation at this age. */
    public static boolean isStructureUnlocked(ResourceLocation structureId, String currentAgeId) {
        String unlockAgeId = current.structureUnlockAge().get(structureId);
        return unlockAgeId == null || isAtLeast(currentAgeId, unlockAgeId);
    }

    /** Checks whether a structure has an explicit datapack unlock rule. */
    public static boolean isStructureManaged(ResourceLocation structureId) {
        return current.structureUnlockAge().containsKey(structureId);
    }

    /** Returns all structure IDs configured for age-based world generation. */
    public static Set<ResourceLocation> getConfiguredStructureIds() {
        return current.structureUnlockAge().keySet();
    }

    /** Returns whether a dimension is available at the world's current age. */
    public static boolean isDimensionUnlocked(ResourceLocation dimensionId, String currentAgeId) {
        String unlockAgeId = current.dimensionUnlockAge().get(dimensionId);
        return unlockAgeId == null || isAtLeast(currentAgeId, unlockAgeId);
    }

    /** Returns the required age for a configured dimension, if one exists. */
    public static Optional<String> getDimensionUnlockAgeId(ResourceLocation dimensionId) {
        return Optional.ofNullable(current.dimensionUnlockAge().get(dimensionId));
    }

    /** Checks whether a dimension has an explicit age unlock rule. */
    public static boolean isDimensionManaged(ResourceLocation dimensionId) {
        return current.dimensionUnlockAge().containsKey(dimensionId);
    }

    /** Checks whether a placed feature is available at the world's current age. */
    public static boolean isPlacedFeatureUnlocked(ResourceLocation featureId, String currentAgeId) {
        String unlockAgeId = current.placedFeatureUnlockAge().get(featureId);
        return unlockAgeId == null || isAtLeast(currentAgeId, unlockAgeId);
    }

    /** Checks whether a placed feature has an explicit age rule. */
    public static boolean isPlacedFeatureManaged(ResourceLocation featureId) {
        return current.placedFeatureUnlockAge().containsKey(featureId);
    }

    /** Returns the age that unlocks a placed feature, or null when it has no age rule. */
    public static String getPlacedFeatureUnlockAgeId(ResourceLocation featureId) {
        return current.placedFeatureUnlockAge().get(featureId);
    }

    /** Returns the opt-in retro-generation rules keyed by placed-feature ID. */
    public static Map<ResourceLocation, PlacedFeatureRetroRule> getPlacedFeatureRetroRules() {
        return current.placedFeatureRetroRules();
    }

    /** Returns retro rules that replay a biome tag's age-gated decorations, keyed by {@link BiomeFeatureRetroRule#key()}. */
    public static Map<String, BiomeFeatureRetroRule> getBiomeFeatureRetroRules() {
        return current.biomeFeatureRetroRules();
    }

    /** Checks an item's explicit exception age first, then falls back to its mod's namespace lock. */
    public static boolean isItemUnlocked(ResourceLocation itemId, String currentAgeId) {
        String unlockAgeId = current.itemUnlockAge().get(itemId);
        if (unlockAgeId != null) {
            return isAtLeast(currentAgeId, unlockAgeId);
        }
        return isModUnlocked(itemId.getNamespace(), currentAgeId);
    }

    /** Checks whether an item has an explicit age rule distinct from its mod's namespace rule. */
    public static boolean hasItemUnlockRule(ResourceLocation itemId) {
        return current.itemUnlockAge().containsKey(itemId);
    }

    /** Checks whether an ID has either an explicit recipe rule or an inherited mod lock. */
    public static boolean isRecipeManaged(ResourceLocation recipeId) {
        return current.recipeUnlockAge().containsKey(recipeId)
            || current.modUnlockAge().containsKey(recipeId.getNamespace());
    }

    /** Returns explicitly age-assigned recipe IDs that have not reached their assigned age. */
    public static List<ResourceLocation> getLockedRecipeIds(String currentAgeId) {
        return current.recipeUnlockAge().entrySet().stream()
            .filter(entry -> !isAtLeast(currentAgeId, entry.getValue()))
            .map(Map.Entry::getKey)
            .sorted()
            .toList();
    }

    /** Returns mod namespaces whose configured unlock age is later than the supplied age. */
    public static Set<String> getLockedModIds(String currentAgeId) {
        return current.modUnlockAge().entrySet().stream()
            .filter(entry -> !isAtLeast(currentAgeId, entry.getValue()))
            .map(Map.Entry::getKey)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** Returns item IDs whose explicit exception is active at the supplied age. */
    public static Set<ResourceLocation> getUnlockedItemIds(String currentAgeId) {
        return current.itemUnlockAge().entrySet().stream()
            .filter(entry -> isAtLeast(currentAgeId, entry.getValue()))
            .map(Map.Entry::getKey)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
    }

    /** Returns all recipe IDs with age rules so player recipe books can be reconciled. */
    public static Set<ResourceLocation> getConfiguredRecipeIds() {
        return current.recipeUnlockAge().keySet();
    }

    /** Parses and validates a complete datapack catalog before it can replace live state. */
    static Snapshot parse(Map<ResourceLocation, JsonElement> resources) {
        List<Age> ages = new ArrayList<>();
        Set<String> ids = new HashSet<>();
        Set<Integer> orders = new HashSet<>();
        Map<String, String> idByDisplayName = new HashMap<>();
        Map<String, String> modUnlockAge = new HashMap<>();
        Map<String, Set<String>> wildSpawnAges = new HashMap<>();
        Map<ResourceLocation, Set<String>> wildSpawnEntityAges = new HashMap<>();
        Map<ResourceLocation, String> recipeUnlockAge = new HashMap<>();
        Map<ResourceLocation, String> itemUnlockAge = new HashMap<>();
        Map<ResourceLocation, String> structureUnlockAge = new HashMap<>();
        Map<ResourceLocation, String> placedFeatureUnlockAge = new HashMap<>();
        Map<ResourceLocation, String> dimensionUnlockAge = new HashMap<>();
        Map<ResourceLocation, PlacedFeatureRetroRule> placedFeatureRetroRules = new HashMap<>();
        Map<String, BiomeFeatureRetroRule> biomeFeatureRetroRules = new HashMap<>();

        for (Map.Entry<ResourceLocation, JsonElement> entry : resources.entrySet()) {
            JsonObject json = GsonHelper.convertToJsonObject(entry.getValue(), entry.getKey().toString());
            String id = GsonHelper.getAsString(json, "id");
            String name = GsonHelper.getAsString(json, "name").trim();
            int order = GsonHelper.getAsInt(json, "order");

            if (!id.matches("[a-z0-9_.-]+")) {
                throw new IllegalArgumentException("Invalid age id '" + id + "' in " + entry.getKey());
            }
            if (name.isBlank()) {
                throw new IllegalArgumentException("Age " + id + " has a blank display name");
            }
            if (order < 0) {
                throw new IllegalArgumentException("Age " + id + " has a negative order");
            }
            if (!ids.add(id)) {
                throw new IllegalArgumentException("Duplicate age id: " + id);
            }
            if (!orders.add(order)) {
                throw new IllegalArgumentException("Duplicate age order: " + order);
            }
            String normalizedName = name.toLowerCase(Locale.ROOT);
            if (idByDisplayName.putIfAbsent(normalizedName, id) != null) {
                throw new IllegalArgumentException("Duplicate age display name: " + name);
            }
            List<String> lockedModIds = new ArrayList<>();
            JsonArray modIds = json.has("locked_mod_ids") ? GsonHelper.getAsJsonArray(json, "locked_mod_ids") : new JsonArray();
            for (JsonElement modIdElement : modIds) {
                String modId = modIdElement.getAsString();
                if (!modId.matches("[a-z0-9_.-]+")) {
                    throw new IllegalArgumentException("Invalid mod ID '" + modId + "' in age " + id);
                }
                if (modUnlockAge.putIfAbsent(modId, id) != null) {
                    throw new IllegalArgumentException("Mod ID is assigned to more than one unlock age: " + modId);
                }
                lockedModIds.add(modId);
            }
            JsonArray wildSpawnModIds = json.has("wild_spawn_mod_ids")
                ? GsonHelper.getAsJsonArray(json, "wild_spawn_mod_ids")
                : new JsonArray();
            for (JsonElement modIdElement : wildSpawnModIds) {
                String modId = modIdElement.getAsString();
                if (!modId.matches("[a-z0-9_.-]+")) {
                    throw new IllegalArgumentException("Invalid wild-spawn mod ID '" + modId + "' in age " + id);
                }
                wildSpawnAges.computeIfAbsent(modId, ignored -> new HashSet<>()).add(id);
            }
            JsonArray wildSpawnEntityIds = json.has("wild_spawn_entity_ids")
                ? GsonHelper.getAsJsonArray(json, "wild_spawn_entity_ids")
                : new JsonArray();
            for (JsonElement entityIdElement : wildSpawnEntityIds) {
                ResourceLocation entityId = ResourceLocation.tryParse(entityIdElement.getAsString());
                if (entityId == null) {
                    throw new IllegalArgumentException("Invalid wild-spawn entity ID '" + entityIdElement.getAsString() + "' in age " + id);
                }
                wildSpawnEntityAges.computeIfAbsent(entityId, ignored -> new HashSet<>()).add(id);
            }
            List<ResourceLocation> unlockRecipeIds = new ArrayList<>();
            JsonArray recipeIds = json.has("unlock_recipe_ids")
                ? GsonHelper.getAsJsonArray(json, "unlock_recipe_ids")
                : new JsonArray();
            for (JsonElement recipeIdElement : recipeIds) {
                ResourceLocation recipeId = ResourceLocation.tryParse(recipeIdElement.getAsString());
                if (recipeId == null) {
                    throw new IllegalArgumentException("Invalid recipe ID '" + recipeIdElement.getAsString() + "' in age " + id);
                }
                if (recipeUnlockAge.putIfAbsent(recipeId, id) != null) {
                    throw new IllegalArgumentException("Recipe is assigned to more than one unlock age: " + recipeId);
                }
                unlockRecipeIds.add(recipeId);
            }
            List<ResourceLocation> unlockItemIds = new ArrayList<>();
            JsonArray itemIds = json.has("unlock_item_ids")
                ? GsonHelper.getAsJsonArray(json, "unlock_item_ids")
                : new JsonArray();
            for (JsonElement itemIdElement : itemIds) {
                ResourceLocation itemId = ResourceLocation.tryParse(itemIdElement.getAsString());
                if (itemId == null) {
                    throw new IllegalArgumentException("Invalid item ID '" + itemIdElement.getAsString() + "' in age " + id);
                }
                if (itemUnlockAge.putIfAbsent(itemId, id) != null) {
                    throw new IllegalArgumentException("Item is assigned to more than one unlock age: " + itemId);
                }
                unlockItemIds.add(itemId);
            }
            JsonArray structureIds = json.has("unlock_structure_ids")
                ? GsonHelper.getAsJsonArray(json, "unlock_structure_ids")
                : new JsonArray();
            for (JsonElement structureIdElement : structureIds) {
                ResourceLocation structureId = ResourceLocation.tryParse(structureIdElement.getAsString());
                if (structureId == null) {
                    throw new IllegalArgumentException("Invalid structure ID '" + structureIdElement.getAsString() + "' in age " + id);
                }
                if (structureUnlockAge.putIfAbsent(structureId, id) != null) {
                    throw new IllegalArgumentException("Structure is assigned to more than one unlock age: " + structureId);
                }
            }
            JsonArray placedFeatureIds = json.has("unlock_placed_feature_ids")
                ? GsonHelper.getAsJsonArray(json, "unlock_placed_feature_ids")
                : new JsonArray();
            for (JsonElement featureIdElement : placedFeatureIds) {
                ResourceLocation featureId = ResourceLocation.tryParse(featureIdElement.getAsString());
                if (featureId == null) {
                    throw new IllegalArgumentException("Invalid placed feature ID '" + featureIdElement.getAsString() + "' in age " + id);
                }
                if (placedFeatureUnlockAge.putIfAbsent(featureId, id) != null) {
                    throw new IllegalArgumentException("Placed feature is assigned to more than one unlock age: " + featureId);
                }
            }
            JsonArray dimensionIds = json.has("unlock_dimension_ids")
                ? GsonHelper.getAsJsonArray(json, "unlock_dimension_ids")
                : new JsonArray();
            for (JsonElement dimensionIdElement : dimensionIds) {
                ResourceLocation dimensionId = ResourceLocation.tryParse(dimensionIdElement.getAsString());
                if (dimensionId == null) {
                    throw new IllegalArgumentException("Invalid dimension ID '" + dimensionIdElement.getAsString() + "' in age " + id);
                }
                if (dimensionUnlockAge.putIfAbsent(dimensionId, id) != null) {
                    throw new IllegalArgumentException("Dimension is assigned to more than one unlock age: " + dimensionId);
                }
            }
            JsonArray retroFeatureEntries = json.has("retro_generate_placed_features")
                ? GsonHelper.getAsJsonArray(json, "retro_generate_placed_features")
                : new JsonArray();
            for (JsonElement retroFeatureElement : retroFeatureEntries) {
                JsonObject retroFeature = GsonHelper.convertToJsonObject(retroFeatureElement, "retro-generation rule in age " + id);
                String featureIdString = GsonHelper.getAsString(retroFeature, "id");
                ResourceLocation featureId = ResourceLocation.tryParse(featureIdString);
                if (featureId == null) {
                    throw new IllegalArgumentException("Invalid retro-generated placed feature ID '" + featureIdString + "' in age " + id);
                }
                int radiusChunks = GsonHelper.getAsInt(retroFeature, "radius_chunks");
                if (radiusChunks < 0 || radiusChunks > 8) {
                    throw new IllegalArgumentException("Placed feature retro-generation radius must be between 0 and 8 for " + featureId);
                }
                JsonArray retroDimensions = GsonHelper.getAsJsonArray(retroFeature, "dimensions");
                Set<ResourceLocation> dimensionSet = new HashSet<>();
                for (JsonElement dimensionElement : retroDimensions) {
                    ResourceLocation dimensionId = ResourceLocation.tryParse(dimensionElement.getAsString());
                    if (dimensionId == null) {
                        throw new IllegalArgumentException("Invalid retro-generation dimension ID '" + dimensionElement.getAsString() + "' for " + featureId);
                    }
                    dimensionSet.add(dimensionId);
                }
                if (placedFeatureRetroRules.putIfAbsent(
                    featureId,
                    new PlacedFeatureRetroRule(id, radiusChunks, Set.copyOf(dimensionSet))
                ) != null) {
                    throw new IllegalArgumentException("Placed feature has more than one retro-generation rule: " + featureId);
                }
            }
            JsonArray biomeRetroEntries = json.has("retro_generate_biome_features")
                ? GsonHelper.getAsJsonArray(json, "retro_generate_biome_features")
                : new JsonArray();
            for (JsonElement biomeRetroElement : biomeRetroEntries) {
                JsonObject biomeRetro = GsonHelper.convertToJsonObject(biomeRetroElement, "biome retro-generation rule in age " + id);
                String tagIdString = GsonHelper.getAsString(biomeRetro, "biome_tag");
                ResourceLocation tagId = ResourceLocation.tryParse(tagIdString);
                if (tagId == null) {
                    throw new IllegalArgumentException("Invalid retro-generation biome tag ID '" + tagIdString + "' in age " + id);
                }
                int radiusChunks = GsonHelper.getAsInt(biomeRetro, "radius_chunks");
                if (radiusChunks < 0 || radiusChunks > 8) {
                    throw new IllegalArgumentException("Biome retro-generation radius must be between 0 and 8 for #" + tagId);
                }
                Set<ResourceLocation> dimensionSet = new HashSet<>();
                for (JsonElement dimensionElement : GsonHelper.getAsJsonArray(biomeRetro, "dimensions")) {
                    ResourceLocation dimensionId = ResourceLocation.tryParse(dimensionElement.getAsString());
                    if (dimensionId == null) {
                        throw new IllegalArgumentException("Invalid retro-generation dimension ID '" + dimensionElement.getAsString() + "' for #" + tagId);
                    }
                    dimensionSet.add(dimensionId);
                }
                BiomeRetroPlacement placement = BiomeRetroPlacement.CHUNK_ORIGIN;
                if (biomeRetro.has("placement")) {
                    String placementName = GsonHelper.getAsString(biomeRetro, "placement");
                    placement = switch (placementName) {
                        case "chunk_origin" -> BiomeRetroPlacement.CHUNK_ORIGIN;
                        case "center_scan" -> BiomeRetroPlacement.CENTER_SCAN;
                        default -> throw new IllegalArgumentException("Unknown biome retro-generation placement '" + placementName + "' for #" + tagId);
                    };
                }
                ResourceLocation biomeId = null;
                if (biomeRetro.has("biome")) {
                    biomeId = ResourceLocation.tryParse(GsonHelper.getAsString(biomeRetro, "biome"));
                    if (biomeId == null) {
                        throw new IllegalArgumentException("Invalid retro-generation biome ID for #" + tagId + " in age " + id);
                    }
                }
                Set<ResourceLocation> afterStructureIds = new HashSet<>();
                if (biomeRetro.has("after_structure_ids")) {
                    for (JsonElement structureElement : GsonHelper.getAsJsonArray(biomeRetro, "after_structure_ids")) {
                        ResourceLocation structureId = ResourceLocation.tryParse(structureElement.getAsString());
                        if (structureId == null) {
                            throw new IllegalArgumentException("Invalid after_structure_ids entry '" + structureElement.getAsString() + "' for #" + tagId);
                        }
                        afterStructureIds.add(structureId);
                    }
                }
                int structureReachChunks = GsonHelper.getAsInt(biomeRetro, "structure_reach_chunks", 12);
                if (structureReachChunks < 0 || structureReachChunks > 32) {
                    throw new IllegalArgumentException("structure_reach_chunks must be between 0 and 32 for #" + tagId);
                }
                BiomeFeatureRetroRule biomeRule = new BiomeFeatureRetroRule(
                    id, tagId, biomeId, placement, radiusChunks, Set.copyOf(dimensionSet), Set.copyOf(afterStructureIds), structureReachChunks
                );
                if (biomeFeatureRetroRules.putIfAbsent(biomeRule.key(), biomeRule) != null) {
                    throw new IllegalArgumentException("Age " + id + " has more than one retro-generation rule for #" + tagId + (biomeId == null ? "" : " and biome " + biomeId));
                }
            }
            ages.add(new Age(id, name, order, List.copyOf(lockedModIds), List.copyOf(unlockRecipeIds)));
        }

        for (Map.Entry<ResourceLocation, String> entry : recipeUnlockAge.entrySet()) {
            if (!ids.contains(entry.getValue())) {
                throw new IllegalArgumentException("Recipe " + entry.getKey() + " references unknown age " + entry.getValue());
            }
        }
        for (Map.Entry<ResourceLocation, String> entry : itemUnlockAge.entrySet()) {
            if (!ids.contains(entry.getValue())) {
                throw new IllegalArgumentException("Item " + entry.getKey() + " references unknown age " + entry.getValue());
            }
        }
        for (Map.Entry<ResourceLocation, String> entry : structureUnlockAge.entrySet()) {
            if (!ids.contains(entry.getValue())) {
                throw new IllegalArgumentException("Structure " + entry.getKey() + " references unknown age " + entry.getValue());
            }
        }
        for (Map.Entry<ResourceLocation, String> entry : placedFeatureUnlockAge.entrySet()) {
            if (!ids.contains(entry.getValue())) {
                throw new IllegalArgumentException("Placed feature " + entry.getKey() + " references unknown age " + entry.getValue());
            }
        }
        for (Map.Entry<ResourceLocation, String> entry : dimensionUnlockAge.entrySet()) {
            if (!ids.contains(entry.getValue())) {
                throw new IllegalArgumentException("Dimension " + entry.getKey() + " references unknown age " + entry.getValue());
            }
        }
        for (Map.Entry<ResourceLocation, PlacedFeatureRetroRule> entry : placedFeatureRetroRules.entrySet()) {
            if (!entry.getValue().unlockAgeId().equals(placedFeatureUnlockAge.get(entry.getKey()))) {
                throw new IllegalArgumentException(
                    "Retro-generated placed feature " + entry.getKey() + " must be unlocked in the same age that enables retro-generation"
                );
            }
        }

        for (BiomeFeatureRetroRule rule : biomeFeatureRetroRules.values()) {
            for (ResourceLocation structureId : rule.afterStructureIds()) {
                if (!rule.unlockAgeId().equals(structureUnlockAge.get(structureId))) {
                    throw new IllegalArgumentException(
                        "Structure " + structureId + " in after_structure_ids must be unlocked in the same age as its biome retro-generation rule"
                    );
                }
            }
        }

        if (ages.isEmpty()) {
            throw new IllegalArgumentException("The age catalog must contain at least one age");
        }
        ages.sort(Comparator.comparingInt(Age::order));
        Map<String, Age> byId = new HashMap<>();
        for (Age age : ages) {
            byId.put(age.id(), age);
        }
        Map<ResourceLocation, Set<String>> frozenWildSpawnEntityAges = new HashMap<>();
        wildSpawnEntityAges.forEach((entityId, allowedAges) -> frozenWildSpawnEntityAges.put(entityId, Set.copyOf(allowedAges)));
        Set<String> wildSpawnEntityNamespaces = wildSpawnEntityAges.keySet().stream()
            .map(ResourceLocation::getNamespace)
            .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return new Snapshot(
            List.copyOf(ages),
            Map.copyOf(byId),
            Map.copyOf(idByDisplayName),
            Map.copyOf(modUnlockAge),
            freezeSets(wildSpawnAges),
            Map.copyOf(frozenWildSpawnEntityAges),
            wildSpawnEntityNamespaces,
            Map.copyOf(recipeUnlockAge),
            Map.copyOf(itemUnlockAge),
            Map.copyOf(structureUnlockAge),
            Map.copyOf(placedFeatureUnlockAge),
            Map.copyOf(dimensionUnlockAge),
            Map.copyOf(placedFeatureRetroRules),
            Map.copyOf(biomeFeatureRetroRules)
        );
    }

    /** Copies nested mutable age sets into an immutable map for the live catalog snapshot. */
    private static Map<String, Set<String>> freezeSets(Map<String, Set<String>> values) {
        Map<String, Set<String>> frozen = new HashMap<>();
        values.forEach((key, value) -> frozen.put(key, Set.copyOf(value)));
        return Map.copyOf(frozen);
    }

    /** Atomically publishes a validated catalog snapshot to all readers. */
    static void replace(Snapshot snapshot) {
        current = snapshot;
    }

    /** Immutable definition for one progression age and its mod unlocks. */
    public record Age(
        String id,
        String name,
        int order,
        List<String> lockedModIds,
        List<ResourceLocation> unlockRecipeIds
    ) {
    }

    /** Describes the bounded dimensions in which a placed feature may be retro-generated. */
    public record PlacedFeatureRetroRule(String unlockAgeId, int radiusChunks, Set<ResourceLocation> dimensions) {
    }

    /** Retro rule for one age and biome tag; each age may add its own rule for the same tag. */
    public record BiomeFeatureRetroRule(
        String unlockAgeId,
        ResourceLocation biomeTagId,
        @Nullable ResourceLocation biomeId,
        BiomeRetroPlacement placement,
        int radiusChunks,
        Set<ResourceLocation> dimensions,
        Set<ResourceLocation> afterStructureIds,
        int structureReachChunks
    ) {
        /** Stable key that also forms the persisted handler ID, so each age and biome keeps separate one-shot state. */
        public String key() {
            String key = unlockAgeId + "/" + biomeTagId.getNamespace() + "/" + biomeTagId.getPath();
            return biomeId == null ? key : key + "/biome/" + biomeId.getNamespace() + "/" + biomeId.getPath();
        }
    }

    /** How a biome retro rule reproduces the source mod's decoration anchor. */
    public enum BiomeRetroPlacement {
        /** Vanilla decoration: every chunk replays the tagged biomes' features from its minimum corner. */
        CHUNK_ORIGIN,
        /** Alex's Caves style: the first tagged biome found scanning the chunk-centre column picks the features. */
        CENTER_SCAN
    }

    /** Immutable indexes used to answer age, display-name, and mod-unlock lookups. */
    record Snapshot(
        List<Age> ages,
        Map<String, Age> byId,
        Map<String, String> idByDisplayName,
        Map<String, String> modUnlockAge,
        Map<String, Set<String>> wildSpawnAges,
        Map<ResourceLocation, Set<String>> wildSpawnEntityAges,
        Set<String> wildSpawnEntityNamespaces,
        Map<ResourceLocation, String> recipeUnlockAge,
        Map<ResourceLocation, String> itemUnlockAge,
        Map<ResourceLocation, String> structureUnlockAge,
        Map<ResourceLocation, String> placedFeatureUnlockAge,
        Map<ResourceLocation, String> dimensionUnlockAge,
        Map<ResourceLocation, PlacedFeatureRetroRule> placedFeatureRetroRules,
        Map<String, BiomeFeatureRetroRule> biomeFeatureRetroRules
    ) {
        /** Creates the empty pre-reload state used before datapack resources are available. */
        private static Snapshot empty() {
            return new Snapshot(
                List.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Set.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of()
            );
        }
    }

    static final class ReloadListener extends SimpleJsonResourceReloadListener {
        /** Reads JSON resources beneath data/<namespace>/ages/. */
        ReloadListener() {
            super(new Gson(), "ages");
        }

        /** Keeps the previous catalog intact if any resource makes the new catalog invalid. */
        @Override
        protected void apply(Map<ResourceLocation, JsonElement> resources, ResourceManager resourceManager, ProfilerFiller profiler) {
            try {
                Snapshot snapshot = AgeCatalog.parse(resources);
                AgeCatalog.replace(snapshot);
                LOGGER.info("Loaded {} ages", snapshot.ages().size());
                net.minecraft.server.MinecraftServer server = net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
                if (server != null) {
                    RetroGenerationScheduler.onAgeChanged(server, AgeSavedData.get(server).getCurrentAgeId());
                    DimensionAccessEvents.enforceCurrentDimensions(server);
                    AgeCraftingRules.refreshOpenCraftingMenus(server);
                    AgeRecipeBookSync.syncAll(server);
                    AgeRecipeNetworking.sendToAll(server);
                }
            } catch (RuntimeException exception) {
                LOGGER.error("Rejected invalid age catalog; keeping the previous valid catalog", exception);
            }
        }
    }
}