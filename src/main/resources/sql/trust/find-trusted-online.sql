SELECT trusted_mc_name
FROM trust_edges
WHERE owner_mc_name = :ownerPlayer
  AND trusted_mc_name IN (<onlinePlayers>)
