package io.github.mebsic.core.menu;

import com.mongodb.client.model.Filters;
import io.github.mebsic.core.CorePlugin;
import io.github.mebsic.core.model.Rank;
import io.github.mebsic.core.service.PubSubService;
import io.github.mebsic.core.store.BuildWhitelistStore;
import io.github.mebsic.core.util.CommonMessages;
import io.github.mebsic.core.util.CustomHeadUtil;
import io.github.mebsic.core.util.HycopyExperienceUtil;
import io.github.mebsic.core.util.MojangApi;
import io.github.mebsic.core.util.NetworkConstants;
import io.github.mebsic.core.util.RankFormatUtil;
import io.github.mebsic.core.util.RankUtil;
import org.bson.Document;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.scheduler.BukkitRunnable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class InvitesMenu extends Menu {
    private static final int PAGE_SIZE = 21;
    private static final int PREVIOUS_SLOT = 45;
    private static final int CLOSE_SLOT = 49;
    private static final int INVITE_SLOT = 50;
    private static final int NEXT_SLOT = 53;
    private static final int[] PLAYER_SLOTS = {
            10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25,
            28, 29, 30, 31, 32, 33, 34
    };
    private static final Comparator<InvitedPlayer> PLAYER_ORDER = Comparator
            .comparing((InvitedPlayer player) -> player.name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(player -> player.uuid);

    private final CorePlugin plugin;
    private final List<InvitedPlayer> players;
    private final Map<Integer, InvitedPlayer> slots = new HashMap<>();
    private final int page;
    private boolean busy;

    private InvitesMenu(CorePlugin plugin, List<InvitedPlayer> players, int page) {
        super(page == 1 ? "Invites" : "Invites (Page " + page + ")", 54);
        this.plugin = plugin;
        this.players = players;
        this.page = page;
    }

    public static void openFor(CorePlugin plugin, Player viewer) {
        if (!canManage(plugin, viewer)) {
            return;
        }
        BuildWhitelistStore store = plugin.getBuildWhitelistStore();
        if (store == null) {
            viewer.sendMessage(ChatColor.RED + "MongoDB is not enabled!");
            return;
        }
        UUID viewerId = viewer.getUniqueId();
        Inventory previousInventory = viewer.getOpenInventory().getTopInventory();
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                boolean allowed = store.isWhitelisted(viewerId);
                List<InvitedPlayer> players = allowed ? loadPlayers(plugin, store) : new ArrayList<>();
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (!canManage(plugin, viewer) || !isViewingInventory(viewer, previousInventory)) {
                        return;
                    }
                    if (!allowed) {
                        viewer.sendMessage(ChatColor.RED + CommonMessages.BUILD_SERVER_NOT_INVITED);
                        return;
                    }
                    openSnapshot(plugin, viewer, players, 1);
                });
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Failed to load build invites: " + ex.getMessage());
                Bukkit.getScheduler().runTask(plugin, () -> {
                    if (viewer.isOnline()) {
                        viewer.sendMessage(ChatColor.RED + "Failed to load invites! Please try again later.");
                    }
                });
            }
        });
    }

    private static void openSnapshot(CorePlugin plugin, Player viewer, List<InvitedPlayer> players, int requestedPage) {
        if (!canManage(plugin, viewer)) {
            return;
        }
        int page = Math.max(1, Math.min(requestedPage, totalPages(players)));
        InvitesMenu menu = new InvitesMenu(plugin, players, page);
        menu.open(viewer);
        new BukkitRunnable() {
            @Override
            public void run() {
                if (!menu.isViewing(viewer)) {
                    cancel();
                    return;
                }
                if (!menu.refreshHeads(viewer, viewer.getOpenInventory().getTopInventory())) {
                    cancel();
                }
            }
        }.runTaskTimer(plugin, 20L, 20L);
    }

    private static boolean canManage(CorePlugin plugin, Player player) {
        return player != null && player.isOnline() && plugin.getServerType() != null
                && plugin.getServerType().isBuild() && RankUtil.hasAtLeast(plugin, player, Rank.STAFF);
    }

    private static int totalPages(List<InvitedPlayer> players) {
        return Math.max(1, (players.size() + PAGE_SIZE - 1) / PAGE_SIZE);
    }

    @Override
    protected void populate(Player viewer, Inventory inventory) {
        slots.clear();
        int start = (page - 1) * PAGE_SIZE;
        for (int index = 0; index < PLAYER_SLOTS.length && start + index < players.size(); index++) {
            InvitedPlayer target = players.get(start + index);
            int slot = PLAYER_SLOTS[index];
            slots.put(slot, target);
            set(inventory, slot, target.head(plugin, viewer.getUniqueId()));
        }
        if (players.isEmpty()) {
            ItemStack empty = item(Material.STAINED_GLASS_PANE, ChatColor.RED + "No invited players!");
            empty.setDurability((short) 14);
            set(inventory, 22, empty);
        }
        if (page > 1) {
            set(inventory, PREVIOUS_SLOT, item(Material.ARROW, ChatColor.GREEN + "Previous Page"));
        }
        set(inventory, CLOSE_SLOT, item(Material.BARRIER, ChatColor.RED + "Close"));
        ItemStack invite = item(Material.SKULL_ITEM, ChatColor.GREEN + "Invite",
                ChatColor.GRAY + "Use this feature to easily invite a",
                ChatColor.GRAY + "specific player.");
        invite.setDurability((short) 3);
        set(inventory, INVITE_SLOT, invite);
        if (page < totalPages(players)) {
            set(inventory, NEXT_SLOT, item(Material.ARROW, ChatColor.GREEN + "Next Page"));
        }
    }

    private boolean refreshHeads(Player viewer, Inventory inventory) {
        boolean loading = false;
        for (Map.Entry<Integer, InvitedPlayer> slot : slots.entrySet()) {
            ItemStack head = slot.getValue().head(plugin, viewer.getUniqueId());
            if (!Objects.equals(head, inventory.getItem(slot.getKey()))) {
                set(inventory, slot.getKey(), head);
            }
            if (slot.getValue().texture == null) {
                loading = true;
            }
        }
        return loading;
    }

    @Override
    public void onClick(MenuClick click) {
        Player viewer = click.getPlayer();
        int slot = click.getRawSlot();
        if (slot == CLOSE_SLOT) {
            onNextTick(viewer, viewer::closeInventory);
            return;
        }
        if (busy || !canManage(plugin, viewer)) {
            return;
        }
        if (slot == PREVIOUS_SLOT && page > 1) {
            onNextTick(viewer, () -> openSnapshot(plugin, viewer, players, page - 1));
        } else if (slot == NEXT_SLOT && page < totalPages(players)) {
            onNextTick(viewer, () -> openSnapshot(plugin, viewer, players, page + 1));
        } else if (slot == INVITE_SLOT) {
            onNextTick(viewer, () -> AnvilInput.open(plugin, viewer, "Enter a player name", ChatColor.GREEN + "Invite",
                    text -> invite(viewer, text),
                    () -> openSnapshot(plugin, viewer, players, page)));
        } else {
            InvitedPlayer target = slots.get(slot);
            if (target != null) {
                changeWhitelist(viewer, target.name, target.uuid, false);
            }
        }
    }

    private void invite(Player viewer, String text) {
        String name = text == null ? "" : text.trim();
        if (!name.matches("[A-Za-z0-9_]{1,16}")) {
            viewer.sendMessage(ChatColor.RED + CommonMessages.PLAYER_NOT_FOUND_COMMAND);
            openSnapshot(plugin, viewer, players, page);
            return;
        }
        Player target = Bukkit.getPlayerExact(name);
        changeWhitelist(viewer, target == null ? name : target.getName(),
                target == null ? null : target.getUniqueId(), true);
    }

    private void changeWhitelist(Player viewer, String name, UUID targetId, boolean inviting) {
        if (busy || !canManage(plugin, viewer)) {
            return;
        }
        UUID viewerId = viewer.getUniqueId();
        if (!inviting && viewerId.equals(targetId)) {
            viewer.sendMessage(ChatColor.RED + "You cannot remove yourself!");
            return;
        }
        BuildWhitelistStore store = plugin.getBuildWhitelistStore();
        Inventory previousInventory = viewer.getOpenInventory().getTopInventory();
        busy = true;
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                UUID uuid = targetId == null ? MojangApi.lookupUuid(name) : targetId;
                if (uuid == null) {
                    completeChange(viewer, previousInventory, players,
                            ChatColor.RED + CommonMessages.PLAYER_NOT_FOUND_COMMAND, false);
                    return;
                }
                InvitedPlayer target = new InvitedPlayer(uuid, name);
                if (inviting) {
                    Document profile = plugin.getMongoManager().getProfiles().find(Filters.eq("uuid", uuid.toString())).first();
                    if (profile != null) {
                        target.applyProfile(profile);
                    }
                }
                if (!store.isWhitelisted(viewerId)) {
                    completeChange(viewer, previousInventory, players,
                            ChatColor.RED + CommonMessages.BUILD_SERVER_NOT_INVITED, true);
                    return;
                }
                boolean changed = inviting ? store.invite(uuid, target.name, viewerId.toString()) : store.remove(uuid);
                if (changed) {
                    publishUpdate(uuid);
                }
                List<InvitedPlayer> updated = new ArrayList<>(players);
                if (inviting) {
                    if (updated.stream().noneMatch(player -> player.uuid.equals(uuid))) {
                        updated.add(target);
                    }
                } else {
                    updated.removeIf(player -> player.uuid.equals(uuid));
                }
                updated.sort(PLAYER_ORDER);
                String message = inviting
                        ? target.name + (changed ? " has been invited!" : " is already invited!")
                        : name + (changed ? " was removed!" : " is not invited!");
                completeChange(viewer, previousInventory, updated, (changed ? ChatColor.GREEN : ChatColor.RED) + message, false);
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Failed to update the build whitelist: " + ex.getMessage());
                completeChange(viewer, previousInventory, players,
                        ChatColor.RED + "Failed to update the build whitelist! Please try again later.", false);
            }
        });
    }

    private void completeChange(Player viewer, Inventory previousInventory, List<InvitedPlayer> updated,
                                String message, boolean close) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            busy = false;
            if (!viewer.isOnline()) {
                return;
            }
            viewer.sendMessage(message);
            if (!isViewingInventory(viewer, previousInventory)) {
                return;
            }
            if (close || !canManage(plugin, viewer)) {
                viewer.closeInventory();
            } else {
                openSnapshot(plugin, viewer, updated, page);
            }
        });
    }

    private void publishUpdate(UUID uuid) {
        PubSubService pubSub = plugin.getPubSubService();
        if (pubSub != null) {
            try {
                pubSub.publish(NetworkConstants.BUILD_WHITELIST_UPDATE_CHANNEL, uuid.toString());
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Failed to publish the build whitelist update: " + ex.getMessage());
            }
        }
    }

    private void onNextTick(Player viewer, Runnable action) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (isViewing(viewer)) {
                action.run();
            }
        });
    }

    private boolean isViewing(Player viewer) {
        return viewer.isOnline() && viewer.getOpenInventory().getTopInventory().getHolder() instanceof MenuHolder
                && ((MenuHolder) viewer.getOpenInventory().getTopInventory().getHolder()).getMenu() == this;
    }

    private static boolean isViewingInventory(Player viewer, Inventory expected) {
        return viewer.isOnline() && expected.equals(viewer.getOpenInventory().getTopInventory());
    }

    private static List<InvitedPlayer> loadPlayers(CorePlugin plugin, BuildWhitelistStore store) {
        Map<String, InvitedPlayer> byUuid = new HashMap<>();
        for (BuildWhitelistStore.Entry entry : store.list()) {
            byUuid.put(entry.getUuid().toString(), new InvitedPlayer(entry.getUuid(), entry.getName()));
        }
        if (!byUuid.isEmpty()) {
            for (Document profile : plugin.getMongoManager().getProfiles().find(Filters.in("uuid", byUuid.keySet()))
                    .projection(new Document("uuid", 1).append("name", 1).append("rank", 1)
                            .append("hycopyExperience", 1).append("plusColor", 1).append("mvpPlusPlusPrefixColor", 1))) {
                InvitedPlayer player = byUuid.get(profile.getString("uuid"));
                if (player != null) {
                    player.applyProfile(profile);
                }
            }
        }
        List<InvitedPlayer> players = new ArrayList<>(byUuid.values());
        players.sort(PLAYER_ORDER);
        return players;
    }

    private static final class InvitedPlayer {
        private final UUID uuid;
        private String name;
        private String displayName;
        private String texture;
        private ItemStack icon;

        private InvitedPlayer(UUID uuid, String name) {
            this.uuid = uuid;
            this.name = name;
            this.displayName = ChatColor.GRAY + name;
        }

        private void applyProfile(Document profile) {
            String currentName = profile.getString("name");
            if (currentName != null && !currentName.trim().isEmpty()) {
                name = currentName;
            }
            Rank rank = Rank.DEFAULT;
            String storedRank = profile.getString("rank");
            if (storedRank != null) {
                try {
                    rank = Rank.valueOf(storedRank);
                } catch (IllegalArgumentException ignored) {
                }
            }
            Number experience = profile.get("hycopyExperience", Number.class);
            int level = experience == null ? 0 : HycopyExperienceUtil.getLevel(experience.longValue());
            String prefixColor = profile.getString("mvpPlusPlusPrefixColor");
            displayName = RankFormatUtil.buildPrefix(rank, level, profile.getString("plusColor"), prefixColor)
                    + RankFormatUtil.baseColor(rank, prefixColor) + name;
        }

        private ItemStack head(CorePlugin plugin, UUID viewerId) {
            if (icon != null && texture != null) {
                return icon;
            }
            String latest = CustomHeadUtil.getPlayerTexture(plugin, uuid);
            if (icon == null || (latest != null && !latest.isEmpty() && !latest.equals(texture))) {
                if (latest != null && !latest.isEmpty()) {
                    texture = latest;
                }
                icon = CustomHeadUtil.createPlayerHead(texture);
                ItemMeta meta = icon.getItemMeta();
                meta.setDisplayName(displayName);
                if (!uuid.equals(viewerId)) {
                    meta.setLore(Arrays.asList("", ChatColor.YELLOW + "Click to remove!"));
                }
                icon.setItemMeta(meta);
            }
            return icon;
        }
    }
}
