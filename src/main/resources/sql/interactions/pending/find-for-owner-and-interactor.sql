-- All warning rows of one owner and interactor pair, ordered the same way as find-top-for-owner.
-- No trust or report joins here, those are decided per pair and the caller passes a pair that is still undecided.
SELECT id, interactor_player, owner,
       count_break_blocks, count_placed_blocks, count_interact_containers,
       wid, region_corner_a_x, region_corner_a_z, region_corner_b_x, region_corner_b_z
FROM interaction_counts
WHERE owner = :owner
  AND interactor_player = :interactor
  AND skip_reason IS NULL
ORDER BY
  CASE WHEN :biggest = 1 THEN
    count_break_blocks + count_placed_blocks + count_interact_containers
  END DESC,
  updated_at DESC,
  id DESC
