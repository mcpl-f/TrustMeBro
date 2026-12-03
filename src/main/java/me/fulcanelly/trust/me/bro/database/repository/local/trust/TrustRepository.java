package me.fulcanelly.trust.me.bro.database.repository.local.trust;

import java.sql.SQLException;
import java.util.List;

import lombok.RequiredArgsConstructor;
import me.fulcanelly.trust.me.bro.database.SqlResources;
import me.fulcanelly.trust.me.bro.database.SqliteJdbi;
import me.fulcanelly.trust.me.bro.database.repository.model.Platform;

@RequiredArgsConstructor
public final class TrustRepository {

    private final SqliteJdbi database;

    public boolean isTrusted(String ownerPlayer, String trustedPlayer) throws SQLException {
        return database.withHandle(handle -> handle.createQuery(
                        "SELECT 1 FROM trust_edges WHERE owner_mc_name = :owner AND trusted_mc_name = :trusted")
                .bind("owner", ownerPlayer)
                .bind("trusted", trustedPlayer)
                .mapTo(Integer.class)
                .findOne()
                .isPresent());
    }

    public void trust(
            String ownerPlayer,
            String trustedPlayer,
            Platform platform,
            Long platformUserId
    ) throws SQLException {
        database.withHandle(handle -> handle.createUpdate(SqlResources.load("trust/insert"))
                .bind("owner", ownerPlayer)
                .bind("trusted", trustedPlayer)
                .bind("createdAt", System.currentTimeMillis())
                .bind("platform", platform.databaseValue())
                .bind("platformUserId", platformUserId)
                .execute());
    }

    /**
     * Compatibility for callers using the pre-platform API.
     * New entry points must pass their platform explicitly.
     */
    @Deprecated
    public void trust(String ownerPlayer, String trustedPlayer, Long platformUserId) throws SQLException {
        trust(ownerPlayer, trustedPlayer, Platform.TG, platformUserId);
    }

    public void untrust(String ownerPlayer, String trustedPlayer) throws SQLException {
        database.withHandle(handle -> handle.createUpdate(
                        "DELETE FROM trust_edges WHERE owner_mc_name = :owner AND trusted_mc_name = :trusted")
                .bind("owner", ownerPlayer)
                .bind("trusted", trustedPlayer)
                .execute());
    }

    /**
     * Owners who trust {@code trustedPlayer} (trusters), a page of {@code limit} rows after {@code offset}.
     *
     * <p>Not "trustees" — a trustee is the person being trusted; a truster grants trust.
     */
    public List<String> findTrusters(String trustedPlayer, int limit, int offset) throws SQLException {
        return database.withHandle(handle -> handle.createQuery(SqlResources.load("trust/find-trusters"))
                .bind("trustedPlayer", trustedPlayer)
                .bind("limit", limit)
                .bind("offset", offset)
                .mapTo(String.class)
                .list());
    }

    /** Trust edges between currently online players, in one database query. */
    public List<TrustEdge> findOnlineTrustEdges(List<String> onlinePlayers) throws SQLException {
        if (onlinePlayers.isEmpty()) {
            return List.of();
        }
        return database.withHandle(handle -> handle.createQuery(SqlResources.load("trust/find-online-trust-edges"))
                .bindList("onlinePlayers", onlinePlayers)
                .map((rs, ctx) -> new TrustEdge(
                        rs.getString("owner_mc_name"),
                        rs.getString("trusted_mc_name")))
                .list());
    }

    public record TrustEdge(String ownerPlayer, String trustedPlayer) {}

    /** Players {@code ownerPlayer} trusts, newest decision first, a page of {@code limit} rows after {@code offset}. */
    public List<String> findTrusted(String ownerPlayer, int limit, int offset) throws SQLException {
        return database.withHandle(handle -> handle.createQuery(SqlResources.load("trust/find-trusted"))
                .bind("ownerPlayer", ownerPlayer)
                .bind("limit", limit)
                .bind("offset", offset)
                .mapTo(String.class)
                .list());
    }

    /** How many owners trust {@code trustedPlayer}. */
    public int countTrusters(String trustedPlayer) throws SQLException {
        return database.withHandle(handle -> handle.createQuery(
                        "SELECT COUNT(*) FROM trust_edges WHERE trusted_mc_name = :trusted")
                .bind("trusted", trustedPlayer)
                .mapTo(Integer.class)
                .one());
    }

    /** How many players {@code ownerPlayer} trusts. */
    public int countTrusted(String ownerPlayer) throws SQLException {
        return database.withHandle(handle -> handle.createQuery(
                        "SELECT COUNT(*) FROM trust_edges WHERE owner_mc_name = :owner")
                .bind("owner", ownerPlayer)
                .mapTo(Integer.class)
                .one());
    }
}
