package dev.agesofelysium.ages;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.chunk.ChunkGeneratorStructureState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

/**
 * Replays every age-gated decoration of a biome group in the source mod's order, so features that
 * depend on each other (islands, then their undersides and surfaces, then vegetation) are placed
 * consistently, and optionally only after the structures they build on have been retro-placed.
 */
public final class BiomeFeatureRetroGenerationHandler implements RetroStructureHandler {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final String TASK_PATH_PREFIX = "biome_features/";
    private static final int SCAN_MIN_Y = -64;
    private static final int SCAN_MAX_Y = 64;
    private static final int SCAN_STEP_Y = 16;
    private static final int FOOTPRINT_CACHE_SIZE = 8192;

    /** Structure footprints are deterministic per seed, so dependency checks can reuse them across ticks. */
    private static final Map<String, Optional<BoundingBox>> FOOTPRINT_CACHE = new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Optional<BoundingBox>> eldest) {
            return size() > FOOTPRINT_CACHE_SIZE;
        }
    };

    private final AgeCatalog.BiomeFeatureRetroRule rule;

    private BiomeFeatureRetroGenerationHandler(AgeCatalog.BiomeFeatureRetroRule rule) {
        this.rule = rule;
    }

    /** Discovers biome-tag retro rules from the current age catalog. */
    static List<BiomeFeatureRetroGenerationHandler> discover() {
        return AgeCatalog.getBiomeFeatureRetroRules().values().stream()
            .map(BiomeFeatureRetroGenerationHandler::new)
            .toList();
    }

    /** Resolves a persisted handler ID (age, tag and optional biome) after restart. */
    @Nullable
    static BiomeFeatureRetroGenerationHandler fromTaskId(ResourceLocation taskId) {
        if (!taskId.getNamespace().equals(AgesMod.MOD_ID) || !taskId.getPath().startsWith(TASK_PATH_PREFIX)) {
            return null;
        }
        AgeCatalog.BiomeFeatureRetroRule rule = AgeCatalog.getBiomeFeatureRetroRules()
            .get(taskId.getPath().substring(TASK_PATH_PREFIX.length()));
        return rule == null ? null : new BiomeFeatureRetroGenerationHandler(rule);
    }

    @Override
    public ResourceLocation id() {
        return ResourceLocation.fromNamespaceAndPath(AgesMod.MOD_ID, TASK_PATH_PREFIX + rule.key());
    }

    @Override
    public boolean isUnlocked(String currentAgeId) {
        return AgeCatalog.isAtLeast(currentAgeId, rule.unlockAgeId());
    }

    @Override
    public boolean isApplicableToDimension(ResourceLocation dimensionId) {
        return rule.dimensions().isEmpty() || rule.dimensions().contains(dimensionId);
    }

    @Override
    public boolean isOneShotPerChunk() {
        return true;
    }

    @Override
    @Nullable
    public Candidate findCandidate(ServerLevel level, ChunkPos startChunk) {
        if (!isApplicableToDimension(level.dimension().location())) {
            return null;
        }
        TagKey<Biome> tag = TagKey.create(Registries.BIOME, rule.biomeTagId());
        List<OrderedFeature> features;
        BlockPos centerOrigin = null;
        if (rule.placement() == AgeCatalog.BiomeRetroPlacement.CENTER_SCAN) {
            ScanResult scan = scanChunkCenter(level, startChunk, tag);
            if (scan == null || !matchesBiomeFilter(scan.biome())) {
                return null;
            }
            features = orderedFeaturesOf(List.of(scan.biome()));
            centerOrigin = new BlockPos(startChunk.getMiddleBlockX(), scan.y(), startChunk.getMiddleBlockZ());
        } else {
            if (!mayContainTaggedBiome(level, startChunk, tag)) {
                return null;
            }
            features = mergedFeatures(level.registryAccess(), tag);
        }
        if (features.isEmpty()) {
            return null;
        }

        int radius = rule.radiusChunks();
        BlockPos anchor = centerOrigin;
        return new Candidate(
            startChunk.x - radius,
            startChunk.z - radius,
            startChunk.x + radius,
            startChunk.z + radius,
            () -> placeIfSafe(level, features, startChunk, radius, anchor)
        );
    }

    private boolean matchesBiomeFilter(Holder<Biome> biome) {
        return rule.biomeId() == null || biome.unwrapKey().map(key -> key.location().equals(rule.biomeId())).orElse(false);
    }

    /** Finds the first tagged biome in the chunk-centre column, scanning upward like the source mod. */
    @Nullable
    private static ScanResult scanChunkCenter(ServerLevel level, ChunkPos chunk, TagKey<Biome> tag) {
        for (int y = SCAN_MIN_Y; y <= SCAN_MAX_Y; y += SCAN_STEP_Y) {
            Holder<Biome> biome = level.getBiome(new BlockPos(chunk.getMiddleBlockX(), y, chunk.getMiddleBlockZ()));
            if (biome.is(tag)) {
                return new ScanResult(biome, y);
            }
        }
        return null;
    }

    /** Skips chunks whose surroundings hold no tagged biome; unloaded neighbors are treated as possible. */
    private static boolean mayContainTaggedBiome(ServerLevel level, ChunkPos center, TagKey<Biome> tag) {
        for (int offsetX = -1; offsetX <= 1; offsetX++) {
            for (int offsetZ = -1; offsetZ <= 1; offsetZ++) {
                LevelChunk chunk = level.getChunkSource().getChunkNow(center.x + offsetX, center.z + offsetZ);
                if (chunk == null) {
                    return true;
                }
                for (LevelChunkSection section : chunk.getSections()) {
                    if (section.getBiomes().maybeHas(biome -> biome.is(tag))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Lists the rule's biomes: the single configured biome, or every biome in the tag. */
    private List<Holder<Biome>> ruleBiomes(RegistryAccess registries, TagKey<Biome> tag) {
        Registry<Biome> biomes = registries.registryOrThrow(Registries.BIOME);
        List<Holder<Biome>> result = new ArrayList<>();
        if (rule.biomeId() != null) {
            biomes.getHolder(ResourceKey.create(Registries.BIOME, rule.biomeId())).ifPresent(result::add);
        } else {
            biomes.getTagOrEmpty(tag).forEach(result::add);
        }
        return result;
    }

    /** Merges the biomes' gated features per decoration step, keeping each biome's own order. */
    private List<OrderedFeature> mergedFeatures(RegistryAccess registries, TagKey<Biome> tag) {
        List<List<ResourceLocation>> steps = new ArrayList<>();
        for (Holder<Biome> biome : ruleBiomes(registries, tag)) {
            List<HolderSet<PlacedFeature>> biomeSteps = biome.value().getGenerationSettings().features();
            for (int step = 0; step < biomeSteps.size(); step++) {
                while (steps.size() <= step) {
                    steps.add(new ArrayList<>());
                }
                List<ResourceLocation> merged = steps.get(step);
                int insertAt = 0;
                for (Holder<PlacedFeature> feature : biomeSteps.get(step)) {
                    ResourceLocation featureId = gatedFeatureId(feature);
                    if (featureId == null) {
                        continue;
                    }
                    int existing = merged.indexOf(featureId);
                    if (existing >= 0) {
                        insertAt = Math.max(insertAt, existing + 1);
                    } else {
                        merged.add(insertAt++, featureId);
                    }
                }
            }
        }

        Registry<PlacedFeature> placedFeatures = registries.registryOrThrow(Registries.PLACED_FEATURE);
        List<OrderedFeature> ordered = new ArrayList<>();
        int index = 0;
        for (int step = 0; step < steps.size(); step++) {
            for (ResourceLocation featureId : steps.get(step)) {
                PlacedFeature feature = placedFeatures.get(featureId);
                if (feature != null) {
                    ordered.add(new OrderedFeature(featureId, feature, index, step));
                }
                index++;
            }
        }
        return List.copyOf(ordered);
    }

    /** Lists the biomes' gated features exactly as listed, including repeats across steps. */
    private List<OrderedFeature> orderedFeaturesOf(List<Holder<Biome>> biomes) {
        List<OrderedFeature> ordered = new ArrayList<>();
        int index = 0;
        for (Holder<Biome> biome : biomes) {
            List<HolderSet<PlacedFeature>> biomeSteps = biome.value().getGenerationSettings().features();
            for (int step = 0; step < biomeSteps.size(); step++) {
                for (Holder<PlacedFeature> feature : biomeSteps.get(step)) {
                    ResourceLocation featureId = gatedFeatureId(feature);
                    if (featureId != null) {
                        ordered.add(new OrderedFeature(featureId, feature.value(), index, step));
                    }
                    index++;
                }
            }
        }
        return List.copyOf(ordered);
    }

    /** Returns the feature's ID only when this rule's age is the one that unlocks it. */
    @Nullable
    private ResourceLocation gatedFeatureId(Holder<PlacedFeature> feature) {
        ResourceLocation featureId = feature.unwrapKey().map(key -> key.location()).orElse(null);
        if (featureId == null || !rule.unlockAgeId().equals(AgeCatalog.getPlacedFeatureUnlockAgeId(featureId))) {
            return null;
        }
        return featureId;
    }

    private boolean placeIfSafe(ServerLevel level, List<OrderedFeature> features, ChunkPos startChunk, int radius, @Nullable BlockPos centerOrigin) {
        for (int offsetX = -radius; offsetX <= radius; offsetX++) {
            for (int offsetZ = -radius; offsetZ <= radius; offsetZ++) {
                if (level.getChunkSource().getChunkNow(startChunk.x + offsetX, startChunk.z + offsetZ) == null) {
                    return false;
                }
            }
        }
        if (isWaitingForStructures(level, startChunk, radius)) {
            return false;
        }

        ChunkGenerator generator = level.getChunkSource().getGenerator();
        if (centerOrigin != null) {
            for (OrderedFeature feature : features) {
                RandomSource random = RandomSource.create(level.getSeed() ^ (long) feature.id().hashCode() ^ startChunk.toLong());
                placeOne(level, generator, feature, random, centerOrigin, startChunk);
            }
            return true;
        }

        int originX = startChunk.getMinBlockX();
        int originZ = startChunk.getMinBlockZ();
        BlockPos origin = new BlockPos(originX, level.getMinBuildHeight(), originZ);
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        long decorationSeed = random.setDecorationSeed(level.getSeed(), originX, originZ);
        for (OrderedFeature feature : features) {
            random.setFeatureSeed(decorationSeed, feature.index(), feature.step());
            placeOne(level, generator, feature, random, origin, startChunk);
        }
        return true;
    }

    private static void placeOne(ServerLevel level, ChunkGenerator generator, OrderedFeature feature, RandomSource random, BlockPos origin, ChunkPos chunk) {
        try {
            feature.feature().placeWithBiomeCheck(level, generator, random, origin);
        } catch (RuntimeException exception) {
            // A single failing feature must not make the whole group retry and duplicate earlier features.
            LOGGER.error("Retro-generated feature {} failed at {}", feature.id(), chunk, exception);
        }
    }

    /**
     * Returns true while a not-yet-resolved structure start whose footprint overlaps this task's area still
     * needs retro-placement, so features never run before the terrain they decorate exists.
     */
    private boolean isWaitingForStructures(ServerLevel level, ChunkPos chunk, int radius) {
        if (rule.afterStructureIds().isEmpty()) {
            return false;
        }
        RetroGenerationData data = RetroGenerationData.get(level.getServer());
        ServerChunkCache chunkSource = level.getChunkSource();
        ChunkGenerator generator = chunkSource.getGenerator();
        RandomState randomState = chunkSource.randomState();
        Registry<StructureSet> structureSets = level.registryAccess().registryOrThrow(Registries.STRUCTURE_SET);
        ResourceLocation dimension = level.dimension().location();
        ChunkGeneratorStructureState structureState = null;
        int searchRadius = radius + rule.structureReachChunks();

        for (Map.Entry<ResourceKey<StructureSet>, StructureSet> entry : structureSets.entrySet()) {
            StructureSet structureSet = entry.getValue();
            List<Holder<Structure>> awaited = structureSet.structures().stream()
                .map(StructureSet.StructureSelectionEntry::structure)
                .filter(holder -> holder.unwrapKey().map(key -> rule.afterStructureIds().contains(key.location())).orElse(false))
                .toList();
            if (awaited.isEmpty()) {
                continue;
            }
            if (structureState == null) {
                structureState = generator.createState(level.registryAccess().lookupOrThrow(Registries.STRUCTURE_SET), randomState, level.getSeed());
            }
            ChunkGeneratorStructureState state = structureState;
            if (state.possibleStructureSets().stream().map(Holder::value).noneMatch(possible -> possible == structureSet)) {
                continue;
            }

            ResourceLocation setId = entry.getKey().location();
            for (int startX = chunk.x - searchRadius; startX <= chunk.x + searchRadius; startX++) {
                for (int startZ = chunk.z - searchRadius; startZ <= chunk.z + searchRadius; startZ++) {
                    if (!structureSet.placement().isStructureChunk(state, startX, startZ)) {
                        continue;
                    }
                    ChunkPos start = new ChunkPos(startX, startZ);
                    if (data.isCompleted(dimension, start, setId)) {
                        continue;
                    }
                    LevelChunk startLevelChunk = chunkSource.getChunkNow(startX, startZ);
                    if (startLevelChunk != null && hasExistingStart(startLevelChunk, awaited)) {
                        continue;
                    }
                    for (Holder<Structure> awaitedStructure : awaited) {
                        BoundingBox footprint = footprintOf(level, generator, randomState, awaitedStructure, start);
                        if (footprint != null && overlapsArea(footprint, chunk, radius)) {
                            if (startLevelChunk != null) {
                                // A loaded start chunk may never have been queued, so queue it to avoid waiting forever.
                                data.enqueue(dimension, start, setId);
                            }
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static boolean hasExistingStart(LevelChunk chunk, List<Holder<Structure>> structures) {
        for (Holder<Structure> structure : structures) {
            StructureStart existing = chunk.getStartForStructure(structure.value());
            if (existing != null && existing.isValid()) {
                return true;
            }
        }
        return false;
    }

    /** Computes where a structure start would be placed without placing it; cached because it is deterministic. */
    @Nullable
    private static BoundingBox footprintOf(
        ServerLevel level,
        ChunkGenerator generator,
        RandomState randomState,
        Holder<Structure> structureHolder,
        ChunkPos start
    ) {
        String key = level.dimension().location() + "|" + level.getSeed() + "|"
            + structureHolder.unwrapKey().map(k -> k.location().toString()).orElse("?") + "|" + start.toLong();
        Optional<BoundingBox> cached = FOOTPRINT_CACHE.get(key);
        if (cached != null) {
            return cached.orElse(null);
        }
        Structure structure = structureHolder.value();
        StructureStart generated = structure.generate(
            level.registryAccess(),
            generator,
            generator.getBiomeSource(),
            randomState,
            level.getStructureManager(),
            level.getSeed(),
            start,
            0,
            level,
            structure.biomes()::contains
        );
        Optional<BoundingBox> footprint = generated.isValid() ? Optional.of(generated.getBoundingBox()) : Optional.empty();
        FOOTPRINT_CACHE.put(key, footprint);
        return footprint.orElse(null);
    }

    private static boolean overlapsArea(BoundingBox footprint, ChunkPos chunk, int radius) {
        return Math.floorDiv(footprint.maxX(), 16) >= chunk.x - radius
            && Math.floorDiv(footprint.minX(), 16) <= chunk.x + radius
            && Math.floorDiv(footprint.maxZ(), 16) >= chunk.z - radius
            && Math.floorDiv(footprint.minZ(), 16) <= chunk.z + radius;
    }

    private record ScanResult(Holder<Biome> biome, int y) {
    }

    private record OrderedFeature(ResourceLocation id, PlacedFeature feature, int index, int step) {
    }
}
