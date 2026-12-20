package io.github.mebsic.proxy.command;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Projections;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import io.github.mebsic.core.store.ProfileStore;
import io.github.mebsic.core.util.CommonMessages;
import io.github.mebsic.core.util.NetworkConstants;
import io.github.mebsic.proxy.manager.MongoManager;
import io.github.mebsic.proxy.service.RankResolver;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bson.Document;

import java.util.List;
import java.util.Locale;

public class VersionCommand implements SimpleCommand {
    private final ProxyServer proxy;
    private final RankResolver ranks;
    private final MongoCollection<Document> profiles;

    public VersionCommand(ProxyServer proxy, RankResolver ranks, MongoDatabase database) {
        this.proxy = proxy;
        this.ranks = ranks;
        this.profiles = database == null ? null : database.getCollection(MongoManager.PROFILES_COLLECTION);
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player)) {
            invocation.source().sendMessage(Component.text(CommonMessages.ONLY_PLAYERS_COMMAND, NamedTextColor.RED));
            return;
        }
        Player sender = (Player) invocation.source();
        if (!ranks.isStaff(sender.getUniqueId())) {
            sender.sendMessage(Component.text(CommonMessages.NO_PERMISSION_COMMAND, NamedTextColor.RED));
            return;
        }
        String[] args = invocation.arguments();
        if (args.length != 1) {
            sender.sendMessage(Component.text("Invalid usage! Correct usage:", NamedTextColor.RED));
            sender.sendMessage(Component.text("/version <player>", NamedTextColor.RED));
            return;
        }
        Player online = proxy.getPlayer(args[0]).orElse(null);
        String target;
        ProtocolVersion version;
        if (online != null) {
            target = online.getUsername();
            version = online.getProtocolVersion();
        } else {
            Document profile = findProfile(args[0]);
            if (profile == null) {
                sender.sendMessage(Component.text(CommonMessages.PLAYER_NOT_FOUND_COMMAND, NamedTextColor.RED));
                return;
            }
            target = profile.getString("name");
            Integer stored = profile.getInteger(NetworkConstants.LAST_PROTOCOL_VERSION_KEY);
            version = stored == null ? null : ProtocolVersion.getProtocolVersion(stored);
        }
        if (version == null || !version.isSupported()) {
            sender.sendMessage(Component.text("No Minecraft version is available for " + target, NamedTextColor.YELLOW));
            return;
        }
        sender.sendMessage(Component.text(target + (online == null ? " last joined on " : " is playing on ")
                + "Minecraft " + version.getVersionIntroducedIn(), NamedTextColor.GREEN));
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length > 1 || !(invocation.source() instanceof Player sender) || !ranks.isStaff(sender.getUniqueId())) {
            return List.of();
        }
        String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        return proxy.getAllPlayers().stream()
                .map(Player::getUsername)
                .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    private Document findProfile(String name) {
        return profiles == null ? null : ProfileStore.findByCurrentName(profiles, name,
                Projections.include("name", NetworkConstants.LAST_PROTOCOL_VERSION_KEY));
    }
}
