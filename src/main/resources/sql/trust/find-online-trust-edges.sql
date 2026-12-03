-- Fetch trust edges where both players are online.
SELECT owner_mc_name, trusted_mc_name
FROM trust_edges
WHERE owner_mc_name IN (<onlinePlayers>)
  AND trusted_mc_name IN (<onlinePlayers>)
