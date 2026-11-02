package dev.agesofelysium.ages;

import com.mojang.logging.LogUtils;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.fml.ModList;
import noobanidus.mods.lootr.common.api.LootrAPI;
import noobanidus.mods.lootr.common.api.data.inventory.ILootrInventory;
import org.slf4j.Logger;

/** Resets Lootr's per-player container inventories; only loaded when Lootr is present. */
final class LootrIntegration {
    private static final Logger LOGGER = LogUtils.getLogger();

    private LootrIntegration() {
    }

    /** Safe entry point: does nothing when Lootr is not installed. */
    static void resetAll(MinecraftServer server) {
        if (!ModList.get().isLoaded("lootr")) {
            return;
        }
        try {
            clearAll(server);
        } catch (LinkageError exception) {
            LOGGER.warn("Lootr is installed but its API is incompatible; containers were not reset", exception);
        }
    }

    private static void clearAll(MinecraftServer server) {
        // Open Lootr menus would otherwise keep showing and refilling the old inventory.
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (hasLootrMenuOpen(player)) {
                player.closeContainer();
            }
        }

        int cleared = 0;
        for (UUID playerId : knownPlayerIds(server)) {
            if (LootrAPI.clearPlayerLoot(playerId)) {
                cleared++;
            }
        }
        LOGGER.info("Age change reset Lootr containers for {} players", cleared);
    }

    private static boolean hasLootrMenuOpen(ServerPlayer player) {
        for (Slot slot : player.containerMenu.slots) {
            if (slot.container instanceof ILootrInventory) {
                return true;
            }
        }
        return false;
    }

    /** Every player who ever joined (playerdata files) plus those online, including offline players. */
    private static Set<UUID> knownPlayerIds(MinecraftServer server) {
        Set<UUID> ids = new HashSet<>();
        server.getPlayerList().getPlayers().forEach(player -> ids.add(player.getUUID()));
        Path playerData = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        if (Files.isDirectory(playerData)) {
            try (Stream<Path> files = Files.list(playerData)) {
                files.map(path -> path.getFileName().toString())
                    .filter(name -> name.endsWith(".dat"))
                    .forEach(name -> {
                        try {
                            ids.add(UUID.fromString(name.substring(0, name.length() - 4)));
                        } catch (IllegalArgumentException ignored) {
                            // Not a player UUID file.
                        }
                    });
            } catch (IOException exception) {
                LOGGER.warn("Could not list player data for Lootr reset", exception);
            }
        }
        return ids;
    }
}
