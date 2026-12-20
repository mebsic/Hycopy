package io.github.mebsic.core.command;

import io.github.mebsic.core.CorePlugin;
import io.github.mebsic.core.menu.ProfileMenu;
import io.github.mebsic.core.model.Profile;
import io.github.mebsic.core.model.ProfileStatus;
import io.github.mebsic.core.store.ProfileStore;
import io.github.mebsic.core.util.CommonMessages;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

public class ProfileCommand implements TabExecutor {
    private static final String PROFILE_UNAVAILABLE = ChatColor.RED + "This player's profile is unavailable!";

    private final CorePlugin plugin;
    private final Map<UUID, Object> pendingLookups = new HashMap<>();

    public ProfileCommand(CorePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + CommonMessages.ONLY_PLAYERS_COMMAND);
            return true;
        }
        if (!isLobby()) {
            sender.sendMessage(ChatColor.RED + CommonMessages.LOBBY_ONLY_COMMAND);
            return true;
        }
        Player viewer = (Player) sender;
        UUID viewerId = viewer.getUniqueId();
        pendingLookups.remove(viewerId);
        if (args.length > 1) {
            sender.sendMessage(ChatColor.RED + "Invalid usage! Correct usage:");
            sender.sendMessage(ChatColor.RED + "/" + label + " [player]");
            return true;
        }
        if (args.length == 0 || viewer.getName().equalsIgnoreCase(args[0])) {
            Profile ownProfile = plugin.getProfile(viewerId);
            if (ownProfile == null) {
                viewer.sendMessage(ChatColor.RED + CommonMessages.PROFILE_LOADING);
            } else {
                new ProfileMenu(plugin, viewer, ownProfile).open(viewer);
            }
            return true;
        }
        String targetName = args[0];
        Player target = Bukkit.getPlayerExact(targetName);
        if (target != null) {
            showProfile(viewer, plugin.getProfile(target.getUniqueId()));
            return true;
        }
        ProfileStore store = plugin.getProfileStore();
        if (store == null || !targetName.matches("[A-Za-z0-9_]{1,16}")) {
            viewer.sendMessage(PROFILE_UNAVAILABLE);
            return true;
        }
        Object lookup = new Object();
        pendingLookups.put(viewerId, lookup);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Profile profile = loadProfile(store, targetName);
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!pendingLookups.remove(viewerId, lookup) || !viewer.isOnline()) {
                    return;
                }
                showProfile(viewer, profile);
            });
        });
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!(sender instanceof Player) || !isLobby() || args.length > 1) {
            return Collections.emptyList();
        }
        Player viewer = (Player) sender;
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        List<String> suggestions = new ArrayList<>();
        for (Player target : Bukkit.getOnlinePlayers()) {
            String name = target.getName();
            if (!name.toLowerCase(Locale.ROOT).startsWith(prefix) || !viewer.canSee(target)) {
                continue;
            }
            Profile profile = plugin.getProfile(target.getUniqueId());
            if (target.equals(viewer) || profile == null
                    || (!profile.isVanished() && profile.getStatus() != ProfileStatus.APPEAR_OFFLINE)) {
                suggestions.add(name);
            }
        }
        suggestions.sort(String.CASE_INSENSITIVE_ORDER);
        return suggestions;
    }

    private boolean isLobby() {
        return plugin.getServerType() != null && plugin.getServerType().isHub();
    }

    private void showProfile(Player viewer, Profile profile) {
        if (profile == null) {
            viewer.sendMessage(PROFILE_UNAVAILABLE);
        } else {
            new ProfileMenu(plugin, viewer, profile).open(viewer);
        }
    }

    private Profile loadProfile(ProfileStore store, String name) {
        try {
            return store.loadByName(name);
        } catch (RuntimeException error) {
            plugin.getLogger().log(Level.WARNING, "Could not load profile for " + name, error);
            return null;
        }
    }
}
