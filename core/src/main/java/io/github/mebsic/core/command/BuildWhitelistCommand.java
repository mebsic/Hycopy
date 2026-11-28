package io.github.mebsic.core.command;

import io.github.mebsic.core.CorePlugin;
import io.github.mebsic.core.model.Rank;
import io.github.mebsic.core.service.PubSubService;
import io.github.mebsic.core.store.BuildWhitelistStore;
import io.github.mebsic.core.util.CommonMessages;
import io.github.mebsic.core.util.MojangApi;
import io.github.mebsic.core.util.NetworkConstants;
import io.github.mebsic.core.util.RankUtil;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.UUID;

public final class BuildWhitelistCommand implements CommandExecutor {
    private final CorePlugin plugin;
    private final boolean invite;

    public BuildWhitelistCommand(CorePlugin plugin, boolean invite) {
        this.plugin = plugin;
        this.invite = invite;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player && !RankUtil.hasAtLeast(plugin, (Player) sender, Rank.STAFF)) {
            sender.sendMessage(ChatColor.RED + CommonMessages.NO_PERMISSION_COMMAND);
            return true;
        }
        if (plugin.getServerType() == null || !plugin.getServerType().isBuild()) {
            sender.sendMessage(ChatColor.RED + CommonMessages.UNAVAILABLE_ON_SERVER_COMMAND);
            return true;
        }
        if (args.length != 1) {
            sender.sendMessage(ChatColor.RED + "Invalid usage! Correct usage:");
            sender.sendMessage(ChatColor.RED + (invite ? "/invite <player>" : "/remove <player>"));
            return true;
        }
        String name = args[0];
        if (!name.matches("[A-Za-z0-9_]{1,16}")) {
            sender.sendMessage(ChatColor.RED + CommonMessages.PLAYER_NOT_FOUND_COMMAND);
            return true;
        }
        BuildWhitelistStore store = plugin.getBuildWhitelistStore();
        if (store == null) {
            sender.sendMessage(ChatColor.RED + "MongoDB is not enabled!");
            return true;
        }

        Player onlineTarget = Bukkit.getPlayerExact(name);
        UUID onlineUuid = onlineTarget == null ? null : onlineTarget.getUniqueId();
        String targetName = onlineTarget == null ? name : onlineTarget.getName();
        String addedBy = sender instanceof Player ? ((Player) sender).getUniqueId().toString() : "console";
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                UUID uuid = onlineUuid == null ? MojangApi.lookupUuid(targetName) : onlineUuid;
                if (uuid == null) {
                    reply(sender, ChatColor.RED + CommonMessages.PLAYER_NOT_FOUND_COMMAND);
                    return;
                }
                boolean changed = invite ? store.invite(uuid, targetName, addedBy) : store.remove(uuid);
                if (changed) {
                    publishUpdate(uuid);
                    reply(sender, ChatColor.GREEN + targetName + (invite
                            ? " has been invited!"
                            : " was removed from the whitelist!"));
                } else {
                    reply(sender, ChatColor.RED + targetName + (invite
                            ? " is already invited! Remove them using " + ChatColor.AQUA + "/remove " + targetName
                            : " is not invited! Invite them using " + ChatColor.AQUA + "/invite " + targetName));
                }
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Failed to update the build whitelist: " + ex.getMessage());
                reply(sender, ChatColor.RED + "Failed to update the build whitelist! Please try again later.");
            }
        });
        return true;
    }

    private void publishUpdate(UUID uuid) {
        PubSubService pubSub = plugin.getPubSubService();
        if (pubSub == null) {
            return;
        }
        try {
            pubSub.publish(NetworkConstants.BUILD_WHITELIST_UPDATE_CHANNEL, uuid.toString());
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Failed to publish the build whitelist update: " + ex.getMessage());
        }
    }

    private void reply(CommandSender sender, String message) {
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!(sender instanceof Player) || ((Player) sender).isOnline()) {
                sender.sendMessage(message);
            }
        });
    }
}
