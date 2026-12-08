package me.fulcanelly.trust.me.bro.listener.minecraft.blocks;

import java.util.ArrayList;
import java.util.List;

import lombok.RequiredArgsConstructor;

import org.bukkit.Location;
import org.bukkit.block.BlockState;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

import me.fulcanelly.trust.me.bro.bootstrap.AppContext;

@RequiredArgsConstructor
public final class ContainerInteractionSuspicionListener implements Listener {

    private final AppContext context;

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        /*
         * Count only real player actions in the opened block container.
         * Ignore player inventory clicks, empty no-op clicks, and virtual GUIs.
         */
        if (!(event.getWhoClicked() instanceof Player)) {
            return;
        }

        Inventory clicked = event.getClickedInventory();
        Inventory top = event.getView().getTopInventory();
        if (clicked == null || !clicked.equals(top)) {
            return;
        }
        if (event.getCurrentItem() == null && event.getCursor() == null) {
            return;
        }
        List<Location> locations = containerLocations(top.getHolder());
        if (locations.isEmpty()) {
            return;
        }

        Player player = (Player) event.getWhoClicked();
        var plugin = context.getPlugin();

        Runnable task = () -> context.getServices().getSuspicionDetection()
                .recordContainerAction(player, locations);
        plugin.getServer()
                .getScheduler()
                .runTaskAsynchronously(plugin, task);
    }

    private List<Location> containerLocations(InventoryHolder holder) {
        if (holder instanceof BlockState blockState) {
            return List.of(blockState.getLocation());
        }
        if (holder instanceof DoubleChest doubleChest) {
            List<Location> locations = new ArrayList<>(2);
            if (doubleChest.getLeftSide() instanceof BlockState left) {
                locations.add(left.getLocation());
            }
            if (doubleChest.getRightSide() instanceof BlockState right) {
                locations.add(right.getLocation());
            }
            return locations;
        }
        return List.of();
    }
}
