package io.github.mebsic.proxy.service;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.PluginMessageEvent;
import com.velocitypowered.api.event.player.PlayerChatEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.ConnectionRequestBuilder;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.messages.MinecraftChannelIdentifier;
import com.velocitypowered.api.proxy.player.TabList;
import com.velocitypowered.api.proxy.player.TabListEntry;
import com.velocitypowered.api.proxy.server.RegisteredServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import io.github.mebsic.core.command.LocrawCommand;
import io.github.mebsic.core.server.ServerType;
import io.github.mebsic.core.service.PubSubService;
import io.github.mebsic.core.service.PunishmentService.PunishmentAction;
import io.github.mebsic.core.util.CommonMessages;
import io.github.mebsic.core.util.NetworkConstants;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class LimboService implements SimpleCommand {
    private static final String SERVER_NAME = "limbo";
    private static final long IDLE_NANOS = Duration.ofMinutes(5).toNanos();
    private static final MinecraftChannelIdentifier ACTIVITY_CHANNEL =
            MinecraftChannelIdentifier.from(NetworkConstants.LOBBY_ACTIVITY_CHANNEL);
    private static final Component UNAVAILABLE = Component.text("Limbo is currently unavailable!", NamedTextColor.RED);
    private static final Component ARRIVAL = Component.text("You were spawned in Limbo.", NamedTextColor.RED)
            .append(Component.newline())
            .append(Component.text("/limbo for more information.", NamedTextColor.AQUA));
    private static final Component AFK_ARRIVAL =
            Component.text("You are AFK. Move around to return from AFK.", NamedTextColor.RED);
    private static final Title AFK_TITLE = Title.title(
            Component.text("You are AFK", NamedTextColor.RED),
            Component.text("Move around to return to the lobby.", NamedTextColor.YELLOW),
            Title.Times.times(Duration.ZERO, Duration.ofSeconds(20), Duration.ZERO));
    private static final Component HELP = Component.text(" \n".repeat(10))
            .append(Component.text("The lobby you attempted to join was full or offline.", NamedTextColor.RED))
            .append(Component.newline())
            .append(Component.text("Because of this, you were routed to Limbo, a subset of your own imagination.",
                    NamedTextColor.YELLOW))
            .append(Component.newline())
            .append(Component.text("This place doesn't exist anywhere, and you can stay here as long as you'd like.",
                    NamedTextColor.LIGHT_PURPLE))
            .append(Component.newline())
            .append(Component.text("To return to \"reality\", use ", NamedTextColor.GOLD))
            .append(Component.text("/lobby", NamedTextColor.AQUA))
            .append(Component.text(".", NamedTextColor.GOLD))
            .append(Component.newline())
            .append(Component.text("Watch out, though, as there are things that live in Limbo.", NamedTextColor.DARK_RED));
    private static final Gson GSON = new Gson();

    private final ProxyServer proxy;
    private final ServerRegistryService registry;
    private final Map<UUID, LobbySession> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, LimboVisit> visits = new ConcurrentHashMap<>();
    private final ScheduledTask task;
    private final ScheduledTask titleTask;

    public LimboService(Object plugin, ProxyServer proxy, ServerRegistryService registry, PubSubService pubSub) {
        this.proxy = proxy;
        this.registry = registry;
        proxy.getChannelRegistrar().register(ACTIVITY_CHANNEL);
        proxy.getEventManager().register(plugin, this);
        task = proxy.getScheduler().buildTask(plugin, this::moveIdlePlayers).repeat(Duration.ofSeconds(1)).schedule();
        titleTask = proxy.getScheduler().buildTask(plugin, this::refreshAfkTitles)
                .repeat(Duration.ofSeconds(10)).schedule();
        if (pubSub != null) {
            pubSub.subscribe(NetworkConstants.PUNISHMENT_CHANNEL, this::handlePunishment);
        }
    }

    public void stop() {
        task.cancel();
        titleTask.cancel();
        proxy.getChannelRegistrar().unregister(ACTIVITY_CHANNEL);
        sessions.clear();
        visits.clear();
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player player)) {
            invocation.source().sendMessage(Component.text(CommonMessages.ONLY_PLAYERS_COMMAND, NamedTextColor.RED));
            return;
        }
        if (isInLimbo(player)) {
            player.sendMessage(HELP);
            return;
        }

        RegisteredServer destination = proxy.getServer(SERVER_NAME).orElse(null);
        if (destination == null) {
            player.sendMessage(UNAVAILABLE);
            return;
        }
        connectToLimbo(player, destination, player.getCurrentServer().orElse(null), false);
    }

    public static SimpleCommand whereAmICommand() {
        return new SimpleCommand() {
            @Override
            public boolean hasPermission(Invocation invocation) {
                return invocation.source() instanceof Player player && isInLimbo(player);
            }

            @Override
            public void execute(Invocation invocation) {
                invocation.source().sendMessage(Component.text("You are currently in limbo", NamedTextColor.AQUA));
            }
        };
    }

    public static SimpleCommand locrawCommand() {
        LocrawCommand locraw = new LocrawCommand(() -> SERVER_NAME, () -> ServerType.LIMBO, () -> "");
        return new SimpleCommand() {
            @Override
            public boolean hasPermission(Invocation invocation) {
                return invocation.source() instanceof Player player
                        && (invocation.arguments().length != 0 || isInLimbo(player));
            }

            @Override
            public void execute(Invocation invocation) {
                locraw.execute(invocation.source() instanceof Player, invocation.arguments(),
                        message -> invocation.source().sendMessage(Component.text(message)),
                        message -> invocation.source().sendMessage(Component.text(message, NamedTextColor.RED)));
            }
        };
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        ServerConnection connection = player.getCurrentServer().orElse(null);
        if (connection != null && isLimbo(connection)) {
            sessions.remove(playerId);
            showTabList(player);
            LimboVisit pending = visits.get(playerId);
            if (pending == null) {
                return;
            }
            RegisteredServer source = pending.connection() == null ? null : pending.connection().getServer();
            if (source != event.getPreviousServer()) {
                visits.remove(playerId, pending);
                return;
            }
            if (!pending.afk()) {
                visits.remove(playerId, pending);
                player.sendMessage(ARRIVAL);
            } else if (visits.replace(playerId, pending, new LimboVisit(connection, true, false))) {
                player.sendMessage(AFK_ARRIVAL);
                player.showTitle(AFK_TITLE);
            }
            return;
        }

        LimboVisit visit = visits.remove(playerId);
        if (visit != null && visit.isAfkInLimbo()) {
            player.resetTitle();
        }
        if (connection != null && registry.findServerType(connection.getServerInfo().getName())
                .map(ServerType::isHub).orElse(false)) {
            sessions.put(playerId, new LobbySession(connection, System.nanoTime()));
        } else {
            sessions.remove(playerId);
        }
    }

    private void showTabList(Player player) {
        TabList tabList = player.getTabList();
        tabList.clearAll();
        tabList.addEntry(TabListEntry.builder().tabList(tabList).profile(player.getGameProfile())
                .gameMode(0).listed(true).build());

        Component header = Component.text("You are playing on ", NamedTextColor.AQUA)
                .append(Component.text(NetworkConstants.displayJoinHost().toUpperCase(Locale.ROOT),
                        NamedTextColor.YELLOW, TextDecoration.BOLD));
        Component footer = Component.text("Ranks, Boosters & MORE! ", NamedTextColor.GREEN)
                .append(Component.text("STORE." + NetworkConstants.domain().toUpperCase(Locale.ROOT),
                        NamedTextColor.RED, TextDecoration.BOLD));
        player.sendPlayerListHeaderAndFooter(header, footer);
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        sessions.computeIfPresent(player.getUniqueId(), (id, session) ->
                session.connection().getPlayer() == player ? null : session);
        visits.remove(player.getUniqueId());
    }

    @Subscribe
    public void onPluginMessage(PluginMessageEvent event) {
        if (!ACTIVITY_CHANNEL.equals(event.getIdentifier())) {
            return;
        }
        event.setResult(PluginMessageEvent.ForwardResult.handled());
        if (event.getSource() instanceof ServerConnection source) {
            if (isLimbo(source)) {
                returnToLobby(source);
            } else {
                recordActivity(source);
            }
        }
    }

    @Subscribe
    public void onPlayerChat(PlayerChatEvent event) {
        event.getPlayer().getCurrentServer().ifPresent(this::recordActivity);
    }

    @Subscribe
    public void onCommandExecute(CommandExecuteEvent event) {
        if (event.getCommandSource() instanceof Player player) {
            player.getCurrentServer().ifPresent(this::recordActivity);
        }
    }

    public static boolean isInLimbo(Player player) {
        return player.getCurrentServer().filter(LimboService::isLimbo).isPresent();
    }

    public static boolean isLimboServer(String serverName) {
        return SERVER_NAME.equals(serverName);
    }

    private static boolean isLimbo(ServerConnection connection) {
        return isLimboServer(connection.getServerInfo().getName());
    }

    private void recordActivity(ServerConnection source) {
        sessions.computeIfPresent(source.getPlayer().getUniqueId(), (id, session) ->
                session.connection() == source ? new LobbySession(source, System.nanoTime()) : session);
    }

    private void moveIdlePlayers() {
        RegisteredServer destination = proxy.getServer(SERVER_NAME).orElse(null);
        if (destination == null) {
            return;
        }
        long now = System.nanoTime();
        sessions.forEach((id, session) -> {
            if (now - session.lastActivity() < IDLE_NANOS) {
                return;
            }
            ServerConnection source = session.connection();
            Player player = source.getPlayer();
            if (player.getCurrentServer().orElse(null) == source
                    && sessions.replace(id, session, new LobbySession(source, now))) {
                connectToLimbo(player, destination, source, true);
            }
        });
    }

    private void connectToLimbo(Player player, RegisteredServer destination, ServerConnection source, boolean afk) {
        UUID playerId = player.getUniqueId();
        LimboVisit pending = new LimboVisit(source, afk, false);
        if (visits.putIfAbsent(playerId, pending) != null) {
            return;
        }
        player.createConnectionRequest(destination).connect().whenComplete((result, error) -> {
            if (error == null && result.isSuccessful()) {
                return;
            }
            visits.remove(playerId, pending);
            if (!afk && (error != null || result.getStatus() == ConnectionRequestBuilder.Status.SERVER_DISCONNECTED)) {
                player.sendMessage(UNAVAILABLE);
            }
        });
    }

    private void returnToLobby(ServerConnection source) {
        Player player = source.getPlayer();
        UUID playerId = player.getUniqueId();
        LimboVisit visit = visits.get(playerId);
        if (visit == null || !visit.afk() || visit.connection() != source || visit.returning()
                || player.getCurrentServer().orElse(null) != source) {
            return;
        }
        RegisteredServer lobby = registry.findAvailableHubServer().orElse(null);
        LimboVisit returning = new LimboVisit(source, true, true);
        if (lobby == null || !visits.replace(playerId, visit, returning)) {
            return;
        }
        player.createConnectionRequest(lobby).connect().whenComplete((result, error) -> {
            if (error != null || !result.isSuccessful()) {
                visits.replace(playerId, returning, visit);
            }
        });
    }

    private void refreshAfkTitles() {
        visits.values().forEach(visit -> {
            if (visit.isAfkInLimbo()) {
                Player player = visit.connection().getPlayer();
                if (player.getCurrentServer().orElse(null) == visit.connection()) {
                    player.showTitle(AFK_TITLE);
                }
            }
        });
    }

    private void handlePunishment(String payload) {
        PunishmentAction action;
        UUID target;
        try {
            action = GSON.fromJson(payload, PunishmentAction.class);
            if (action == null || action.getTargetUuid() == null || action.getMessage() == null) {
                return;
            }
            target = UUID.fromString(action.getTargetUuid());
        } catch (JsonParseException | IllegalArgumentException invalid) {
            return;
        }

        proxy.getPlayer(target).filter(LimboService::isInLimbo).ifPresent(player -> {
            Component message = LegacyComponentSerializer.legacySection().deserialize(action.getMessage());
            if ("BAN".equals(action.getType()) || "KICK".equals(action.getType())) {
                player.disconnect(message);
            }
        });
    }

    private record LobbySession(ServerConnection connection, long lastActivity) {
    }

    private record LimboVisit(ServerConnection connection, boolean afk, boolean returning) {
        boolean isAfkInLimbo() {
            return afk && connection != null && isLimbo(connection);
        }
    }
}
