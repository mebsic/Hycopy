package io.github.mebsic.proxy.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import io.github.mebsic.core.store.BuildWhitelistStore;
import io.github.mebsic.core.util.CommonMessages;
import io.github.mebsic.proxy.service.PartyService;
import io.github.mebsic.proxy.service.RankResolver;
import io.github.mebsic.proxy.service.ServerRegistryService;
import io.github.mebsic.proxy.util.Components;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

import java.util.Optional;

public class BuildCommand implements SimpleCommand {
    private static final String BUILD_SERVER_ID = "build";

    private final ServerRegistryService registry;
    private final RankResolver rankResolver;
    private final PartyService parties;
    private final BuildWhitelistStore whitelist;

    public BuildCommand(ServerRegistryService registry, RankResolver rankResolver, PartyService parties,
                        BuildWhitelistStore whitelist) {
        this.registry = registry;
        this.rankResolver = rankResolver;
        this.parties = parties;
        this.whitelist = whitelist;
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player)) {
            invocation.source().sendMessage(Component.text(CommonMessages.ONLY_PLAYERS_COMMAND, NamedTextColor.RED));
            return;
        }

        Player player = (Player) invocation.source();
        try {
            boolean staff = rankResolver != null && rankResolver.isStaff(player.getUniqueId());
            if (!staff && (whitelist == null || !whitelist.isWhitelisted(player.getUniqueId()))) {
                player.sendMessage(Component.text(CommonMessages.NO_PERMISSION_COMMAND, NamedTextColor.RED));
                return;
            }
        } catch (RuntimeException ex) {
            player.sendMessage(Component.text(CommonMessages.BUILD_SERVER_ACCESS_CHECK_FAILED, NamedTextColor.RED));
            return;
        }

        if (registry != null) {
            registry.refresh();
        }

        Optional<RegisteredServer> target = registry == null
                ? Optional.empty()
                : registry.findServerByRegistryId(BUILD_SERVER_ID);

        if (!target.isPresent()) {
            player.sendMessage(Component.text(CommonMessages.BUILD_SERVER_NOT_ONLINE, NamedTextColor.RED));
            return;
        }

        RegisteredServer targetServer = target.get();
        String targetName = targetServer.getServerInfo().getName();
        String currentServerName = player.getCurrentServer()
                .map(server -> server.getServerInfo().getName())
                .orElse("");

        if (targetName.equalsIgnoreCase(currentServerName)) {
            player.sendMessage(Component.text("You are already on the build server!", NamedTextColor.RED));
            return;
        }

        player.createConnectionRequest(targetServer).fireAndForget();
        boolean suppressTransferMessage = parties != null
                && parties.isInParty(player.getUniqueId())
                && !parties.isLeader(player.getUniqueId());
        if (!suppressTransferMessage) {
            player.sendMessage(Components.transferToServer(targetName));
        }
    }
}
