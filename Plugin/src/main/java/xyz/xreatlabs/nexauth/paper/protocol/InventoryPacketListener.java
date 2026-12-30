/*
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package xyz.xreatlabs.nexauth.paper.protocol;

import static xyz.xreatlabs.nexauth.common.config.ConfigurationKeys.HIDE_PLAYER_INVENTORY;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetSlot;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerWindowItems;
import java.util.Collections;
import org.bukkit.entity.Player;
import xyz.xreatlabs.nexauth.paper.PaperNexAuth;

/**
 * Packet listener to hide player inventory for unauthenticated players Only works on Paper/Spigot
 * servers
 */
public class InventoryPacketListener extends PacketListenerAbstract {

  private final PaperNexAuth plugin;
  private final ItemStack emptyItem;
  private final InventoryHider inventoryHider;

  public InventoryPacketListener(PaperNexAuth plugin) {
    super(PacketListenerPriority.HIGH);
    this.plugin = plugin;
    this.emptyItem = ItemStack.builder().type(ItemTypes.AIR).amount(0).build();
    this.inventoryHider = new InventoryHider(plugin);
  }

  // These run for every packet of every player, so the cheap checks come first.

  @Override
  public void onPacketReceive(PacketReceiveEvent event) {
    if (event.isCancelled() || !isInventoryInteraction(event.getPacketType())) return;

    if (hidesInventoryOf(event.getPlayer())) {
      event.setCancelled(true);
    }
  }

  @Override
  public void onPacketSend(PacketSendEvent event) {
    if (event.isCancelled()) return;

    var type = event.getPacketType();
    if (type == PacketType.Play.Server.WINDOW_ITEMS) {
      if (hidesInventoryOf(event.getPlayer())) {
        var window = new WrapperPlayServerWindowItems(event);
        window.setItems(Collections.nCopies(window.getItems().size(), emptyItem));
        if (window.getCarriedItem().isPresent()) window.setCarriedItem(emptyItem);
        event.markForReEncode(true);
      }
    } else if (type == PacketType.Play.Server.SET_SLOT) {
      if (hidesInventoryOf(event.getPlayer())) {
        new WrapperPlayServerSetSlot(event).setItem(emptyItem);
        event.markForReEncode(true);
      }
    } else if (type == PacketType.Play.Server.SET_PLAYER_INVENTORY
        || type == PacketType.Play.Server.SET_CURSOR_ITEM) {
      // Everything is sent again once the player has logged in.
      if (hidesInventoryOf(event.getPlayer())) {
        event.setCancelled(true);
      }
    }
  }

  private boolean hidesInventoryOf(Object player) {
    return player instanceof Player bukkitPlayer
        && !plugin.getAuthorizationProvider().isAuthorized(bukkitPlayer)
        && plugin.getConfiguration().get(HIDE_PLAYER_INVENTORY);
  }

  private static boolean isInventoryInteraction(PacketTypeCommon packetType) {
    return packetType == PacketType.Play.Client.CLICK_WINDOW
        || packetType == PacketType.Play.Client.CLOSE_WINDOW
        || packetType == PacketType.Play.Client.CREATIVE_INVENTORY_ACTION
        || packetType == PacketType.Play.Client.HELD_ITEM_CHANGE
        || packetType == PacketType.Play.Client.PLAYER_DIGGING
        || packetType == PacketType.Play.Client.PLAYER_BLOCK_PLACEMENT
        || packetType == PacketType.Play.Client.USE_ITEM
        || packetType == PacketType.Play.Client.INTERACT_ENTITY;
  }

  /** Hide inventory by sending empty inventory packets */
  public void hideInventory(Player player) {
    if (!plugin.getConfiguration().get(HIDE_PLAYER_INVENTORY)) return;

    plugin.getLogger().debug("Hiding inventory for unauthenticated player: " + player.getName());

    // Schedule inventory hiding on next tick
    plugin
        .getBootstrap()
        .getServer()
        .getScheduler()
        .runTask(
            plugin.getBootstrap(),
            () -> {
              try {
                // Send empty inventory to client
                inventoryHider.sendEmptyInventory(player);

              } catch (Exception e) {
                plugin
                    .getLogger()
                    .warn(
                        "Failed to hide inventory for player "
                            + player.getName()
                            + ": "
                            + e.getMessage());
              }
            });
  }

  /** Reveal inventory by updating the player's inventory */
  public void revealInventory(Player player) {
    if (!plugin.getConfiguration().get(HIDE_PLAYER_INVENTORY)) return;

    plugin.getLogger().debug("Revealing inventory for authenticated player: " + player.getName());

    // Schedule inventory reveal on next tick
    plugin
        .getBootstrap()
        .getServer()
        .getScheduler()
        .runTask(
            plugin.getBootstrap(),
            () -> {
              try {
                // Force client to refresh inventory with real items
                player.updateInventory();
                // Slot changes were ignored meanwhile; go back to the one the server knows.
                player.getInventory().setHeldItemSlot(player.getInventory().getHeldItemSlot());

              } catch (Exception e) {
                plugin
                    .getLogger()
                    .warn(
                        "Failed to reveal inventory for player "
                            + player.getName()
                            + ": "
                            + e.getMessage());
              }
            });
  }
}
