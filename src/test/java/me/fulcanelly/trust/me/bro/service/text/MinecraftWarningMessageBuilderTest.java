package me.fulcanelly.trust.me.bro.service.text;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.Set;

import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import me.fulcanelly.trust.me.bro.bootstrap.bundles.LocalRepositories;
import me.fulcanelly.trust.me.bro.database.MigrationRunner;
import me.fulcanelly.trust.me.bro.database.repository.coreprotect.CoreProtectReadRepository;
import me.fulcanelly.trust.me.bro.database.repository.model.SuspiciousActionType;
import me.fulcanelly.trust.me.bro.service.util.LocalizationService;

import net.md_5.bungee.api.chat.BaseComponent;

/** The in-game warning as the block owner reads it: real database rows in, chat text out. */
class MinecraftWarningMessageBuilderTest {

    private static final int WORLD = 1;
    private static final int OTHER_WORLD = 2;
    private static final int MERGE_DISTANCE = 500;

    private static final String MESSAGES = """
            minecraft:
              warning:
                header: "{interactor} touched your blocks"
                question: "Trust this player?"
                count-line: "- {count} {label}"
                more-interactions: "more cases: {count}"
                button:
                  trust: "[Trust]"
                  report: "[Report]"
                  trust-hover: "trust"
                  report-hover: "report"
                hint: "/ttrust {interactor} or /treport {interactor}"
            count:
              removed: "broken"
              placed: "placed"
              container-interactions: "containers"
            region:
              at: "> place x: {x}, z: {z}"
              at-named: |
                > region «{name}»
                  x: {x}, z: {z}
            """;

    private Connection connection;
    private LocalRepositories repositories;
    private MinecraftWarningMessageBuilder builder;

    @BeforeEach
    void openFreshDatabase() throws Exception {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        new MigrationRunner(connection).migrate();
        repositories = LocalRepositories.buildFromConnection(connection);
        builder = new MinecraftWarningMessageBuilder(
                messages(),
                // no CoreProtect database: world names are not needed here
                new CoreProtectReadRepository(null, Set::of),
                repositories.getRegions());
    }

    @AfterEach
    void closeDatabase() throws SQLException {
        connection.close();
    }

    /*
     * Alice owns the blocks. Every action below is in its own place, far from the others.
     * A place is (x, z), the ground coordinates in Minecraft. Height (y) is not stored.
     *
     *   what happened, oldest first       what Alice reads
     *   ------------------------------    -----------------------------------------
     *   1. Steve (100, -50)    broke 1    Steve touched your blocks
     *   2. Steve (2000, 300)   placed 1     (4000, -1200)  broke 2    <- Steve's newest
     *   3. Alex  (9000, 700)   chest 1      (2000, 300)    placed 1
     *   4. Steve (4000, -1200) broke 2      more cases: 1             <- (100, -50)
     *                                     [Trust] [Report]            <- about Steve only
     *
     * One warning = one player, at most two places. Alex's action is newer than Steve's
     * second place, but a second player is never mixed in.
     */
    @Test
    void showsTwoCasesOfOnePlayerAndOnlyCountsTheRest() throws SQLException {
        interact("Steve", 100, -50, SuspiciousActionType.BREAK_BLOCK);
        interact("Steve", 2000, 300, SuspiciousActionType.PLACE_BLOCK);
        interact("Alex", 9000, 700, SuspiciousActionType.INTERACT_CONTAINER);
        interact("Steve", 4000, -1200, SuspiciousActionType.BREAK_BLOCK);
        interact("Steve", 4000, -1200, SuspiciousActionType.BREAK_BLOCK);

        assertEquals("""
                Steve touched your blocks

                > place x: 4000, z: -1200
                - 2 broken

                > place x: 2000, z: 300
                - 1 placed

                more cases: 1

                Trust this player?

                [Trust] [Report]

                /ttrust Steve or /treport Steve
                """, warningFor("Alice"));
    }

    /*
     *   pending: Steve (newer), Alex (older)
     *
     *   Alice: /ttrust Steve ──> Steve is decided ──> next warning is about Alex
     *                                                 (one case, so no "more cases" line)
     */
    @Test
    void movesOnToTheNextPlayerOnceTheFirstIsDecided() throws SQLException {
        interact("Alex", 9000, 700, SuspiciousActionType.INTERACT_CONTAINER);
        interact("Steve", 100, -50, SuspiciousActionType.BREAK_BLOCK);

        repositories.getTrust().trust("Alice", "Steve", null);

        assertEquals("""
                Alex touched your blocks

                > place x: 9000, z: 700
                - 1 containers

                Trust this player?

                [Trust] [Report]

                /ttrust Alex or /treport Alex
                """, warningFor("Alice"));
    }

    /*
     * A named region is a square on the ground, given by its centre (x, z) and radius.
     * A place gets the names of all regions of its own world that are within 500 blocks.
     *
     *   world 1, seen from above, along z = 0
     *
     *     [ Spawn ] <---- 200 ----> A <------- 450 -------> [ Farm ]
     *     x -100..100             x=300                     x 750..850
     *
     *     B (x=5000, z=1000)   too far from Spawn and Farm.
     *                          "Mine" covers this very spot, but in world 2.
     *
     *   what Alice reads
     *     region «Spawn / Farm»  x: 300, z: 0       <- A, both regions are near
     *     place x: 5000, z: 1000                    <- B, no name
     */
    @Test
    void namesEveryRegionNearAPlaceInTheSameWorld() throws SQLException {
        region("Spawn", WORLD, 0, 0, 100);
        region("Farm", WORLD, 800, 0, 50);
        region("Mine", OTHER_WORLD, 5000, 1000, 100);
        interact("Steve", 5000, 1000, SuspiciousActionType.BREAK_BLOCK);
        interact("Steve", 300, 0, SuspiciousActionType.INTERACT_CONTAINER);

        assertEquals("""
                Steve touched your blocks

                > region «Spawn / Farm»
                  x: 300, z: 0
                - 1 containers

                > place x: 5000, z: 1000
                - 1 broken

                Trust this player?

                [Trust] [Report]

                /ttrust Steve or /treport Steve
                """, warningFor("Alice"));
    }

    private void region(String name, int world, int centerX, int centerZ, int radius) throws SQLException {
        repositories.getRegions().insert(name, false, "Admin", world, centerX, centerZ, radius);
    }

    private void interact(String interactor, int x, int z, SuspiciousActionType action) throws SQLException {
        repositories.getInteractionWrites()
                .incrementInActivityBox(interactor, "Alice", WORLD, x, z, MERGE_DISTANCE, action);
    }

    private String warningFor(String owner) throws SQLException {
        var cases = repositories.getPendingInteractions().findPendingOfTopInteractor(owner, "recent");
        return BaseComponent.toPlainText(builder.build(cases, MERGE_DISTANCE));
    }

    private static LocalizationService messages() {
        Plugin plugin = (Plugin) Proxy.newProxyInstance(
                MinecraftWarningMessageBuilderTest.class.getClassLoader(),
                new Class<?>[] { Plugin.class },
                (proxy, method, args) -> switch (method.getName()) {
                    case "getConfig" -> new YamlConfiguration();
                    case "getResource" -> new ByteArrayInputStream(MESSAGES.getBytes(StandardCharsets.UTF_8));
                    default -> null;
                });
        return new LocalizationService(plugin);
    }
}
