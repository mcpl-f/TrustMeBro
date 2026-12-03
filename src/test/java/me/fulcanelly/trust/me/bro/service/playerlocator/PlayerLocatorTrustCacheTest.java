package me.fulcanelly.trust.me.bro.service.playerlocator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import me.fulcanelly.trust.me.bro.database.MigrationRunner;
import me.fulcanelly.trust.me.bro.database.SqliteJdbi;
import me.fulcanelly.trust.me.bro.database.repository.model.Platform;
import me.fulcanelly.trust.me.bro.database.repository.local.trust.TrustRepository;

public class PlayerLocatorTrustCacheTest {

    private static final List<Player> ONLINE = new ArrayList<>();

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    private Connection connection;
    private TrustRepository trust;
    private PlayerLocatorTrustCache cache;

    @BeforeAll
    static void installServer() {
        Server server = (Server) Proxy.newProxyInstance(
                PlayerLocatorTrustCacheTest.class.getClassLoader(),
                new Class<?>[] { Server.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getOnlinePlayers" -> ONLINE;
                    case "getLogger" -> Logger.getAnonymousLogger();
                    default -> null;
                });
        Bukkit.setServer(server);
    }

    @BeforeEach
    void openFreshDatabase() throws Exception {
        ONLINE.clear();
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        new MigrationRunner(connection).migrate();
        trust = new TrustRepository(new SqliteJdbi(connection));
        // null plugin: only used to log a database failure
        cache = new PlayerLocatorTrustCache(null, trust);
    }

    @AfterEach
    void closeDatabase() throws Exception {
        connection.close();
    }

    /*
     * Trusting someone shares your dot with them.
     *
     *   Alice trusts Bob  ->  Bob sees Alice
     *                         Alice does not see Bob
     */
    @Test
    void trustedPlayerSeesTheOneWhoTrustsThem() throws Exception {
        join("Alice", alice);
        join("Bob", bob);
        trust.trust("Alice", "Bob", Platform.MINECRAFT, null);

        cache.refresh();

        assertTrue(cache.canSee(bob, alice));
        assertFalse(cache.canSee(alice, bob));
    }

    /*
     * A joining player is filtered before their trust is loaded.
     *
     *   Alice joins -> markOnline -> online, hidden from Bob
     *               -> refresh    -> Bob sees Alice
     */
    @Test
    void joiningPlayerIsOnlineButHiddenUntilRefresh() throws Exception {
        join("Bob", bob);
        cache.refresh();
        trust.trust("Alice", "Bob", Platform.MINECRAFT, null);
        join("Alice", alice);

        cache.markOnline(alice);

        assertTrue(cache.isOnline(alice));
        assertFalse(cache.canSee(bob, alice));

        cache.refresh();

        assertTrue(cache.canSee(bob, alice));
    }

    private static void join(String name, UUID id) {
        ONLINE.add((Player) Proxy.newProxyInstance(
                PlayerLocatorTrustCacheTest.class.getClassLoader(),
                new Class<?>[] { Player.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getName" -> name;
                    case "getUniqueId" -> id;
                    default -> null;
                }));
    }
}
