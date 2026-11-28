package io.github.mebsic.core.command;

import io.github.mebsic.core.CorePlugin;
import io.github.mebsic.core.service.HubParkourCommandHandler;
import io.github.mebsic.core.util.CommonMessages;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

public class ParkourCommand implements CommandExecutor {
    private final CorePlugin plugin;

    public ParkourCommand(CorePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + CommonMessages.ONLY_PLAYERS_COMMAND);
            return true;
        }
        Player player = (Player) sender;
        if (plugin.getServerType() == null || !plugin.getServerType().isHub()) {
            return true;
        }
        if (player.isInsideVehicle()) {
            player.sendMessage(ChatColor.RED + ridingRestrictionMessage(args));
            return true;
        }
        HubParkourCommandHandler handler = plugin.getHubParkourCommandHandler();
        if (handler == null) {
            player.sendMessage(ChatColor.RED + "There is no parkour challenge available!");
            return true;
        }
        handler.handleParkourCommand(player, args == null ? new String[0] : args);
        return true;
    }

    private String ridingRestrictionMessage(String[] args) {
        String action = "use that command";
        if (args != null && args.length > 0 && args[0] != null) {
            String subcommand = args[0].trim();
            if ("start".equalsIgnoreCase(subcommand)) {
                action = "start the parkour challenge";
            } else if ("reset".equalsIgnoreCase(subcommand)) {
                action = "reset the parkour challenge";
            } else if ("checkpoint".equalsIgnoreCase(subcommand)) {
                action = "teleport to your last parkour checkpoint";
            } else if ("cancel".equalsIgnoreCase(subcommand)) {
                action = "cancel the parkour challenge";
            }
        }
        return "You cannot " + action + " because you are riding another player!";
    }
}
