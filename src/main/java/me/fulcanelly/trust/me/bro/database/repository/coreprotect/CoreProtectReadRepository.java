package me.fulcanelly.trust.me.bro.database.repository.coreprotect;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

import org.bukkit.Location;
import org.sqlite.SQLiteConfig;

import me.fulcanelly.trust.me.bro.database.SqlResources;
import me.fulcanelly.trust.me.bro.database.SqliteJdbi;

public final class CoreProtectReadRepository {

    private final File databaseFile;
    private final Supplier<Set<String>> bannedOwners;
    private final Map<String, Integer> worldIdCache = new ConcurrentHashMap<>();
    private final Map<Integer, String> worldNameCache = new ConcurrentHashMap<>();

    public CoreProtectReadRepository(File databaseFile, Supplier<Set<String>> bannedOwners) {
        this.databaseFile = databaseFile;
        this.bannedOwners = bannedOwners;
    }

    public boolean isAvailable() {
        return databaseFile != null;
    }

    public Set<String> findBlockOwners(Location location) throws SQLException {
        return findOwners(location, "coreprotect/find-block-owners");
    }

    public Set<String> findContainerOwners(Location location) throws SQLException {
        return findOwners(location, "coreprotect/find-container-owners");
    }

    private Set<String> findOwners(Location location, String sqlResource) throws SQLException {
        var result = new LinkedHashSet<String>();
        var world = location.getWorld();
        if (world == null) {
            return result;
        }
        Integer worldId = findWorldId(world.getName());
        if (worldId == null) {
            return result;
        }

        List<String> users;
        try (var connection = openReadOnlyConnection()) {
            users = new SqliteJdbi(connection).withHandle(handle -> handle
                    .createQuery(SqlResources.load(sqlResource))
                    .bind("worldId", worldId)
                    .bind("x", location.getBlockX())
                    .bind("y", location.getBlockY())
                    .bind("z", location.getBlockZ())
                    .mapTo(String.class)
                    .list());
        }
        if (users.isEmpty()) {
            return result;
        }
        Set<String> banned = bannedOwners.get();
        for (String user : users) {
            if (!user.isBlank() && !banned.contains(user)) {
                result.add(user);
            }
        }
        return result;
    }

    public Integer findWorldId(String worldName) throws SQLException {
        if (!isAvailable() || worldName == null) {
            return null;
        }
        Integer cached = worldIdCache.get(worldName);
        if (cached != null) {
            return cached;
        }
        try (var connection = openReadOnlyConnection()) {
            Integer worldId = new SqliteJdbi(connection).withHandle(handle -> handle
                    .createQuery("SELECT id FROM co_world WHERE world = :world")
                    .bind("world", worldName)
                    .mapTo(Integer.class)
                    .findOne()
                    .orElse(null));
            if (worldId != null) {
                worldIdCache.put(worldName, worldId);
                worldNameCache.putIfAbsent(worldId, worldName);
            }
            return worldId;
        }
    }

    public String findWorldName(int wid) throws SQLException {
        if (!isAvailable()) {
            return null;
        }
        String cached = worldNameCache.get(wid);
        if (cached != null) {
            return cached;
        }
        try (var connection = openReadOnlyConnection()) {
            String worldName = new SqliteJdbi(connection).withHandle(handle -> handle
                    .createQuery("SELECT world FROM co_world WHERE id = :worldId")
                    .bind("worldId", wid)
                    .mapTo(String.class)
                    .findOne()
                    .orElse(null));
            if (worldName != null) {
                worldNameCache.put(wid, worldName);
                worldIdCache.putIfAbsent(worldName, wid);
            }
            return worldName;
        }
    }

    private Connection openReadOnlyConnection() throws SQLException {
        var config = new SQLiteConfig();
        config.setReadOnly(true);
        return DriverManager.getConnection("jdbc:sqlite:" + databaseFile.getAbsolutePath(), config.toProperties());
    }
}
