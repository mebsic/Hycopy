package io.github.mebsic.core.menu;

import io.github.mebsic.core.CorePlugin;
import io.github.mebsic.core.model.Profile;
import io.github.mebsic.core.model.ProfileStatus;
import io.github.mebsic.core.model.Rank;
import io.github.mebsic.core.util.CustomHeadUtil;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class ProfileMenu extends Menu {
    private static final int OVERVIEW_SLOT = 13;
    private static final int CLOSE_SLOT = 31;

    private final CorePlugin plugin;
    private final Profile profile;
    private final NumberFormat numbers = NumberFormat.getIntegerInstance(Locale.US);

    public ProfileMenu(CorePlugin plugin, Player viewer, Profile profile) {
        super(viewer.getUniqueId().equals(profile.getUuid()) ? "My Profile" : profile.getName(), 36);
        this.plugin = plugin;
        this.profile = profile;
    }

    @Override
    protected void populate(Player player, Inventory inventory) {
        Rank rank = profile.getRank() == null ? Rank.DEFAULT : profile.getRank();
        String rankName = rank == Rank.DEFAULT ? "Default" : rank.getPrefix().trim();
        List<String> details = new ArrayList<>();
        details.add(ChatColor.GRAY + "Rank: " + rank.getColor() + rankName);
        details.add(ChatColor.GRAY + "Network Level: " + ChatColor.GREEN + numbers.format(profile.getNetworkLevel()));
        boolean ownProfile = player.getUniqueId().equals(profile.getUuid());
        boolean online = ownProfile || (profile.isOnline() && !profile.isVanished()
                && profile.getStatus() != ProfileStatus.APPEAR_OFFLINE);
        details.add(ChatColor.GRAY + "Status: " + (online ? ChatColor.GREEN + "Online" : ChatColor.RED + "Offline"));
        if (ownProfile) {
            details.add(ChatColor.GRAY + "Gold: " + ChatColor.GOLD + numbers.format(profile.getNetworkGold()));
            details.add(ChatColor.GRAY + "Mystery Dust: " + ChatColor.AQUA + numbers.format(profile.getMysteryDust()));
        }
        String texture = CustomHeadUtil.getPlayerTexture(plugin, profile.getUuid());
        ItemStack head = CustomHeadUtil.createPlayerHead(texture);
        ItemMeta meta = head.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(rank.getColor() + profile.getName());
            meta.setLore(details);
            head.setItemMeta(meta);
        }
        set(inventory, OVERVIEW_SLOT, head);
        set(inventory, CLOSE_SLOT, item(Material.BARRIER, ChatColor.RED + "Close"));
        if (texture == null) {
            refreshHead(player, inventory);
        }
    }

    private void refreshHead(Player viewer, Inventory inventory) {
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!viewer.isOnline() || viewer.getOpenInventory().getTopInventory().getHolder() != inventory.getHolder()) {
                    cancel();
                    return;
                }
                String texture = CustomHeadUtil.getPlayerTexture(plugin, profile.getUuid());
                if (texture != null) {
                    ItemStack head = inventory.getItem(OVERVIEW_SLOT);
                    CustomHeadUtil.applyTexture(head, texture);
                    set(inventory, OVERVIEW_SLOT, head);
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 10L, 10L);
    }

    @Override
    public void onClick(MenuClick click) {
        if (click.getRawSlot() == CLOSE_SLOT) {
            click.getPlayer().closeInventory();
        }
    }
}
