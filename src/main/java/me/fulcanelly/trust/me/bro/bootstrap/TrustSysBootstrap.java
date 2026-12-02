package me.fulcanelly.trust.me.bro.bootstrap;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.bootstrap.bundles.BridgeServices;
import me.fulcanelly.trust.me.bro.bootstrap.bundles.LocalRepositories;
import me.fulcanelly.trust.me.bro.bootstrap.register.MinecraftListenerRegistrar;
import me.fulcanelly.trust.me.bro.bootstrap.register.NotificationJobScheduler;
import me.fulcanelly.trust.me.bro.bootstrap.register.TelegramListenerRegistrar;
import me.fulcanelly.trust.me.bro.database.LocalDatabase;
import me.fulcanelly.trust.me.bro.database.MigrationRunner;
import me.fulcanelly.trust.me.bro.database.repository.coreprotect.CoreProtectReadRepository;
import me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator.PlayerLocatorHook;
import me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator.PlayerLocatorIntegration;

import org.bukkit.plugin.java.JavaPlugin;

/**
 * Orchestrates TrustMeBro startup in the Bukkit lifecycle.
 *
 * This class should read like a sequence of bootstrap steps, not like a bag of
 * construction details. Factories build data/services, registrars perform side
 * effects, and the returned runtime owns shutdown cleanup.
 */
@RequiredArgsConstructor
public final class TrustSysBootstrap {

    private final JavaPlugin plugin;

    public Optional<TrustSysRuntime> start() throws SQLException {
        CoreProtectReadRepository coreProtect = CoreProtectRepositoryFactory.buildFromPlugin(plugin);
        if (!coreProtect.isAvailable()) {
            plugin.getLogger().warning("CoreProtect SQLite database was not found. TrustMeBro disabled.");
            return Optional.empty();
        }

        BridgeServices bridge = BridgeServices.buildFromPlugin(plugin);
        LocalDatabase database = database();
        LocalRepositories repositories = LocalRepositories.buildFromConnection(database.getConnection());
        PlayerLocatorIntegration playerLocator = playerLocator(repositories);
        AppContext app = AppContext.create(plugin, bridge, repositories, coreProtect, playerLocator);

        new MinecraftListenerRegistrar(app).register();
        List<Object> telegramListeners = new TelegramListenerRegistrar(app).register();
        int notificationTaskId = new NotificationJobScheduler(app).start();

        return Optional.of(new TrustSysRuntime(
                plugin,
                database,
                bridge.getEventBus(),
                telegramListeners,
                notificationTaskId,
                playerLocator));
    }

    private PlayerLocatorIntegration playerLocator(LocalRepositories repositories) {
        Logger logger = plugin.getLogger();
        if (!plugin.getConfig().getBoolean("minecraft.player-locator.enabled", true)) {
            logger.info("Player locator filtering is off: disabled in config.");
            return null;
        }
        if (!plugin.getServer().getPluginManager().isPluginEnabled("packetevents")) {
            logger.warning("Player locator filtering is off: PacketEvents is not installed or not enabled.");
            return null;
        }

        // PacketEvents is a soft dependency; its missing classes fail only when this integration is loaded.
        try {
            if (!PlayerLocatorHook.isSupportedServer()) {
                logger.warning("Player locator filtering is off: it needs Minecraft 1.21.6+ and a PacketEvents "
                        + "that supports this server (" + plugin.getServer().getBukkitVersion() + ").");
                return null;
            }
            PlayerLocatorIntegration playerLocator = new PlayerLocatorHook(plugin, repositories.getTrust());
            logger.info("Player locator filtering is on.");
            return playerLocator;
        } catch (LinkageError e) {
            logger.warning("Player locator filtering is off: incompatible PacketEvents (" + e + ").");
            return null;
        }
    }

    private LocalDatabase database() throws SQLException {
        LocalDatabase database = new LocalDatabase(plugin);
        new MigrationRunner(database.getConnection()).migrate();
        return database;
    }
}
