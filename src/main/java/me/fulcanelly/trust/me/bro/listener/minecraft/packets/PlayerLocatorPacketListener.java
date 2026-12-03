package me.fulcanelly.trust.me.bro.listener.minecraft.packets;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;

import me.fulcanelly.trust.me.bro.hooks.packetevents.playerlocator.PlayerLocatorPacketHandler;

/** Receives outgoing PacketEvents packets and delegates waypoint filtering. */
public final class PlayerLocatorPacketListener extends PacketListenerAbstract {

    private final PlayerLocatorPacketHandler packetHandler;

    public PlayerLocatorPacketListener(PlayerLocatorPacketHandler packetHandler) {
        super(PacketListenerPriority.NORMAL);
        this.packetHandler = packetHandler;
    }

    /** Delegate outgoing waypoint packets to the packet handler. */
    @Override
    public void onPacketSend(PacketSendEvent event) {
        packetHandler.onPacketSend(event);
    }
}
