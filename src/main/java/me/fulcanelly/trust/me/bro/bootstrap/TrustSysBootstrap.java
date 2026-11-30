package me.fulcanelly.trust.me.bro.bootstrap;

import java.sql.SQLException;
import java.util.List;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.bootstrap.bundles.BridgeServices;
import me.fulcanelly.trust.me.bro.bootstrap.bundles.LocalRepositories;
import me.fulcanelly.trust.me.bro.bootstrap.register.MinecraftListenerRegistrar;
import me.fulcanelly.trust.me.bro.bootstrap.register.NotificationJobScheduler;
import me.fulcanelly.trust.me.bro.bootstrap.register.TelegramListenerRegistrar;
import me.fulcanelly.trust.me.bro.database.LocalDatabase;
import me.fulcanelly.trust.me.bro.database.MigrationRunner;
import me.fulcanelly.trust.me.bro.database.repository.coreprotect.CoreProtectReadRepository;
import me.fulcanelly.trust.me.bro.database.repository.local.trust.TrustRepository;
import me.fulcanelly.trust.me.bro.listener.minecraft.PlayerLocatorIntegration;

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
        if (!plugin.getConfig().getBoolean("minecraft.player-locator.enabled", true)) {
            return null;
        }
        if (!plugin.getServer().getPluginManager().isPluginEnabled("packetevents")) {
            plugin.getLogger().warning("Player locator filtering is enabled, but PacketEvents is not installed.");
            return null;
        }

        // Keep PacketEvents classes behind this optional runtime boundary so the plugin can start without PacketEvents.
        try {
            return (PlayerLocatorIntegration) Class.forName(
                    "me.fulcanelly.trust.me.bro.listener.minecraft.PlayerLocatorListener")
                    .getConstructor(
                            JavaPlugin.class,
                            TrustRepository.class)
                    .newInstance(plugin, repositories.getTrust());
        } catch (ReflectiveOperationException | LinkageError e) {
            plugin.getLogger().warning("Player locator integration unavailable: " + e.getMessage());
            return null;
        }
    }

    private LocalDatabase database() throws SQLException {
        LocalDatabase database = new LocalDatabase(plugin);
        new MigrationRunner(database.getConnection()).migrate();
        return database;
    }
}
