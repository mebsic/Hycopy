package io.github.mebsic.build.service;

import io.github.mebsic.core.CorePlugin;
import io.github.mebsic.core.model.Profile;
import io.github.mebsic.core.model.Rank;
import io.github.mebsic.core.util.CommonMessages;
import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public class BuildAccessService {
    private static final Set<String> CORE_COMMANDS = immutableSet(
            "ban", "unban", "mute", "unmute", "kick",
            "rank",
            "gamemode", "gm",
            "give", "clear",
            "teleport", "tp",
            "fly", "help"
    );

    private static final Set<String> ALLOWED_CORE_COMMANDS = immutableSet(
            "ban", "unban", "mute", "unmute", "kick", "rank", "gamemode", "gm",
            "teleport", "tp", "clear", "give"
    );

    private final CorePlugin corePlugin;

    public BuildAccessService(CorePlugin corePlugin) {
        this.corePlugin = corePlugin;
    }

    public boolean requireStaff(CommandSender sender) {
        if (!(sender instanceof Player)) {
            sender.sendMessage(ChatColor.RED + CommonMessages.ONLY_PLAYERS_COMMAND);
            return false;
        }
        Player player = (Player) sender;
        if (!isStaff(player)) {
            player.sendMessage(ChatColor.RED + CommonMessages.NO_PERMISSION_COMMAND);
            return false;
        }
        return true;
    }

    public boolean isStaff(Player player) {
        Rank rank = resolveRank(player);
        return rank != null && rank.isAtLeast(Rank.STAFF);
    }

    public Rank resolveRank(Player player) {
        if (player == null || corePlugin == null) {
            return null;
        }
        Profile profile = corePlugin.getProfile(player.getUniqueId());
        if (profile == null) {
            return null;
        }
        return profile.getRank() == null ? Rank.DEFAULT : profile.getRank();
    }

    public void applyBuildDefaults(Player player) {
        if (player == null) {
            return;
        }
        if (!player.isOp()) {
            player.setOp(true);
        }
        if (player.getGameMode() != GameMode.CREATIVE) {
            player.setGameMode(GameMode.CREATIVE);
        }
        player.setAllowFlight(true);
        if (!player.isFlying()) {
            player.setFlying(true);
        }
    }

    public boolean shouldBlockCoreCommand(String commandLine) {
        String label = commandLabel(commandLine);
        if (label.isEmpty()) {
            return false;
        }
        return CORE_COMMANDS.contains(label) && !ALLOWED_CORE_COMMANDS.contains(label);
    }

    private static String commandLabel(String command) {
        if (command == null) {
            return "";
        }
        String trimmed = command.trim();
        if (trimmed.isEmpty() || !trimmed.startsWith("/")) {
            return "";
        }
        String withoutSlash = trimmed.substring(1).trim();
        if (withoutSlash.isEmpty()) {
            return "";
        }
        int spaceIndex = withoutSlash.indexOf(' ');
        String label = spaceIndex < 0 ? withoutSlash : withoutSlash.substring(0, spaceIndex);
        int namespaceIndex = label.indexOf(':');
        if (namespaceIndex >= 0 && namespaceIndex + 1 < label.length()) {
            label = label.substring(namespaceIndex + 1);
        }
        return label.toLowerCase(Locale.ROOT);
    }

    private static Set<String> immutableSet(String... values) {
        if (values == null || values.length == 0) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(values)));
    }
}
