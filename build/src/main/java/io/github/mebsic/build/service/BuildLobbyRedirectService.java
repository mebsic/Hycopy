package io.github.mebsic.build.service;

import com.mongodb.client.MongoCollection;
import io.github.mebsic.core.CorePlugin;
import io.github.mebsic.core.manager.MongoManager;
import io.github.mebsic.core.service.PubSubService;
import io.github.mebsic.core.store.BuildWhitelistStore;
import io.github.mebsic.core.util.CommonMessages;
import io.github.mebsic.core.util.NetworkConstants;
import org.bson.Document;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class BuildLobbyRedirectService {
    private static final String BUNGEE_CHANNEL = "BungeeCord";
    private static final long ACCESS_REFRESH_TICKS = 100L;

    private final JavaPlugin plugin;
    private final CorePlugin corePlugin;
    private final BuildAccessService accessService;
    private final String group;
    private final String currentServerId;
    private final int staleSeconds;
    private final Set<UUID> redirectInFlight;
    private final Set<UUID> admittedPlayers;
    private final Map<UUID, Boolean> pendingWhitelistChecks;
    private BukkitTask accessRefreshTask;
    private volatile boolean shuttingDown;

    public BuildLobbyRedirectService(JavaPlugin plugin,
                                     CorePlugin corePlugin,
                                     BuildAccessService accessService,
                                     int staleSeconds) {
        this.plugin = plugin;
        this.corePlugin = corePlugin;
        this.accessService = accessService;
        this.group = corePlugin == null ? "" : safeString(corePlugin.getConfig().getString("server.group", ""));
        this.currentServerId = corePlugin == null ? "" : safeString(corePlugin.getConfig().getString("server.id", ""));
        this.staleSeconds = Math.max(0, staleSeconds);
        this.redirectInFlight = ConcurrentHashMap.newKeySet();
        this.admittedPlayers = ConcurrentHashMap.newKeySet();
        this.pendingWhitelistChecks = new ConcurrentHashMap<>();
        this.shuttingDown = false;
    }

    public void start() {
        PubSubService pubSub = corePlugin == null ? null : corePlugin.getPubSubService();
        if (pubSub != null) {
            pubSub.subscribe(NetworkConstants.BUILD_WHITELIST_UPDATE_CHANNEL, this::handleWhitelistUpdate);
        }
        accessRefreshTask = plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                validateWhitelistAccess(player.getUniqueId(), false);
            }
        }, ACCESS_REFRESH_TICKS, ACCESS_REFRESH_TICKS);
    }

    public void validateAccess(Player player) {
        if (player == null || !player.isOnline() || shuttingDown) {
            return;
        }

        validateWhitelistAccess(player.getUniqueId(), true);
    }

    private void validateWhitelistAccess(UUID uuid, boolean applyDefaults) {
        if (shuttingDown) {
            return;
        }
        if (pendingWhitelistChecks.putIfAbsent(uuid, applyDefaults) != null) {
            if (applyDefaults) {
                pendingWhitelistChecks.put(uuid, true);
            }
            return;
        }
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            boolean whitelisted = false;
            boolean checkFailed = false;
            try {
                BuildWhitelistStore store = corePlugin == null ? null : corePlugin.getBuildWhitelistStore();
                whitelisted = store != null && store.isWhitelisted(uuid);
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Failed to check build whitelist access for " + uuid + ": " + ex.getMessage());
                checkFailed = true;
            }
            boolean allowed = whitelisted;
            boolean failed = checkFailed;
            runOnMainThread(() -> {
                boolean applyRequestedDefaults = Boolean.TRUE.equals(pendingWhitelistChecks.remove(uuid));
                Player player = plugin.getServer().getPlayer(uuid);
                if (player == null || !player.isOnline()) {
                    return;
                }
                if (allowed) {
                    admittedPlayers.add(uuid);
                    if (applyRequestedDefaults && accessService != null) {
                        accessService.applyBuildDefaults(player);
                    }
                    return;
                }
                boolean wasAdmitted = admittedPlayers.remove(uuid);
                String message = failed ? CommonMessages.BUILD_SERVER_ACCESS_CHECK_FAILED
                        : wasAdmitted ? CommonMessages.BUILD_SERVER_REMOVED : CommonMessages.BUILD_SERVER_NOT_INVITED;
                player.setOp(false);
                redirectUnauthorizedPlayer(uuid, message);
            });
        });
    }

    private void handleWhitelistUpdate(String payload) {
        UUID uuid = parseUuid(payload);
        if (uuid == null) {
            return;
        }
        runOnMainThread(() -> {
            Player player = plugin.getServer().getPlayer(uuid);
            if (player != null && player.isOnline()) {
                validateWhitelistAccess(uuid, false);
            }
        });
    }

    public void onQuit(Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = player.getUniqueId();
        redirectInFlight.remove(uuid);
        admittedPlayers.remove(uuid);
    }

    public void shutdown() {
        shuttingDown = true;
        if (accessRefreshTask != null) {
            accessRefreshTask.cancel();
            accessRefreshTask = null;
        }
        redirectInFlight.clear();
        admittedPlayers.clear();
        pendingWhitelistChecks.clear();
    }

    private void redirectUnauthorizedPlayer(UUID uuid, String message) {
        if (uuid == null || shuttingDown) {
            return;
        }
        if (!redirectInFlight.add(uuid)) {
            return;
        }

        Player player = plugin.getServer().getPlayer(uuid);
        if (player == null || !player.isOnline()) {
            redirectInFlight.remove(uuid);
            return;
        }
        player.sendMessage(ChatColor.RED + message);

        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
            String targetHub;
            try {
                targetHub = findBestHubServerName();
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Failed to find a lobby for " + uuid + ": " + ex.getMessage());
                targetHub = "";
            }
            String destination = targetHub;
            runOnMainThread(() -> {
                try {
                    sendToLobby(uuid, destination);
                } finally {
                    redirectInFlight.remove(uuid);
                }
            });
        });
    }

    private void sendToLobby(UUID uuid, String targetHub) {
        if (uuid == null || shuttingDown) {
            return;
        }
        Player player = plugin.getServer().getPlayer(uuid);
        if (player == null || !player.isOnline()) {
            return;
        }

        String target = safeString(targetHub);
        if (target.isEmpty()) {
            player.kickPlayer(ChatColor.RED + CommonMessages.NO_SERVERS_AVAILABLE);
            return;
        }

        if (!sendConnect(player, target)) {
            player.kickPlayer(ChatColor.RED + CommonMessages.NO_SERVERS_AVAILABLE);
        }
    }

    private boolean sendConnect(Player player, String targetServer) {
        if (player == null || !player.isOnline()) {
            return false;
        }
        String target = safeString(targetServer);
        if (target.isEmpty()) {
            return false;
        }
        Plugin channelPlugin = corePlugin != null ? corePlugin : plugin;
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            DataOutputStream out = new DataOutputStream(bytes);
            out.writeUTF("Connect");
            out.writeUTF(target);
            player.sendPluginMessage(channelPlugin, BUNGEE_CHANNEL, bytes.toByteArray());
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("Failed to send lobby redirect for " + player.getName() + "!\n" + ex.getMessage());
            return false;
        }
    }

    private String findBestHubServerName() {
        MongoManager mongo = corePlugin == null ? null : corePlugin.getMongoManager();
        if (mongo == null) {
            return "";
        }
        MongoCollection<Document> collection = mongo.getServerRegistry();
        if (collection == null) {
            return "";
        }

        long now = System.currentTimeMillis();
        List<Document> scoped = bestHubCandidates(collection, now, true);
        if (scoped.isEmpty()) {
            scoped = bestHubCandidates(collection, now, false);
        }
        if (scoped.isEmpty()) {
            return "";
        }

        scoped.sort(Comparator
                .comparingInt((Document doc) -> safeInt(doc.get("players")))
                .thenComparing(doc -> safeString(doc.getString("_id")).toLowerCase(Locale.ROOT)));

        return safeString(scoped.get(0).getString("_id"));
    }

    private List<Document> bestHubCandidates(MongoCollection<Document> collection, long now, boolean requireGroup) {
        Map<String, Document> latestByServerId = new HashMap<>();
        Map<String, Long> heartbeatByServerId = new HashMap<>();

        for (Document doc : collection.find()) {
            if (!isHubCandidate(doc, now, requireGroup)) {
                continue;
            }
            String serverId = safeString(doc.getString("_id"));
            String key = serverId.toLowerCase(Locale.ROOT);
            long heartbeat = doc.getLong("lastHeartbeat") == null ? Long.MIN_VALUE : doc.getLong("lastHeartbeat");
            Long known = heartbeatByServerId.get(key);
            if (known != null && known >= heartbeat) {
                continue;
            }
            heartbeatByServerId.put(key, heartbeat);
            latestByServerId.put(key, doc);
        }
        return new ArrayList<>(latestByServerId.values());
    }

    private boolean isHubCandidate(Document doc, long now, boolean requireGroup) {
        if (doc == null) {
            return false;
        }

        String type = safeString(doc.getString("type"));
        if (type.isEmpty() || !type.toUpperCase(Locale.ROOT).endsWith("_HUB")) {
            return false;
        }

        String serverId = safeString(doc.getString("_id"));
        if (serverId.isEmpty()) {
            return false;
        }
        if (!currentServerId.isEmpty() && currentServerId.equalsIgnoreCase(serverId)) {
            return false;
        }

        if (requireGroup && !group.isEmpty()) {
            String entryGroup = safeString(doc.getString("group"));
            if (!group.equalsIgnoreCase(entryGroup)) {
                return false;
            }
        }

        String status = safeString(doc.getString("status"));
        if (!status.isEmpty() && !status.equalsIgnoreCase("online")) {
            return false;
        }

        if (staleSeconds > 0) {
            Long heartbeat = doc.getLong("lastHeartbeat");
            if (heartbeat != null && now - heartbeat > staleSeconds * 1000L) {
                return false;
            }
        }
        return true;
    }

    private void runOnMainThread(Runnable task) {
        if (task == null || shuttingDown) {
            return;
        }
        if (Bukkit.isPrimaryThread()) {
            task.run();
            return;
        }
        plugin.getServer().getScheduler().runTask(plugin, task);
    }

    private UUID parseUuid(String raw) {
        if (raw == null || raw.trim().isEmpty()) {
            return null;
        }
        try {
            return UUID.fromString(raw.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    private String safeString(String value) {
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? "" : trimmed;
    }

    private int safeInt(Object value) {
        if (value instanceof Number) {
            return Math.max(0, ((Number) value).intValue());
        }
        if (value == null) {
            return 0;
        }
        try {
            return Math.max(0, Integer.parseInt(String.valueOf(value).trim()));
        } catch (Exception ignored) {
            return 0;
        }
    }
}
