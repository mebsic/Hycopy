package io.github.mebsic.core.command;

import com.google.gson.JsonObject;
import io.github.mebsic.core.server.ServerType;
import io.github.mebsic.core.util.CommonMessages;
import io.github.mebsic.core.util.HubMessageUtil;

import java.util.function.Consumer;
import java.util.function.Supplier;

public final class LocrawCommand {
    private final Supplier<String> serverId;
    private final Supplier<ServerType> serverType;
    private final Supplier<String> activeMapName;

    public LocrawCommand(Supplier<String> serverId, Supplier<ServerType> serverType, Supplier<String> activeMapName) {
        this.serverId = serverId;
        this.serverType = serverType;
        this.activeMapName = activeMapName;
    }

    public void execute(boolean player, String[] args, Consumer<String> sendMessage, Consumer<String> sendError) {
        if (!player) {
            sendError.accept(CommonMessages.ONLY_PLAYERS_COMMAND);
            return;
        }
        if (args.length != 0) {
            sendError.accept("Invalid usage! Correct usage:");
            sendError.accept("/locraw");
            return;
        }

        String id = serverId.get();
        if (id == null || id.trim().isEmpty()) {
            sendError.accept("Cannot find the current server! Please try again later.");
            return;
        }
        id = id.trim();

        JsonObject location = new JsonObject();
        location.addProperty("server", id);
        ServerType type = serverType.get();
        if (type == ServerType.MURDER_MYSTERY_HUB) {
            location.addProperty("gametype", ServerType.MURDER_MYSTERY.getId());
            int lobbyNumber = HubMessageUtil.extractLobbyNumber(id);
            if (lobbyNumber > 0) {
                location.addProperty("lobbyname", "murdermysterylobby" + lobbyNumber);
            }
        } else if (type == ServerType.MURDER_MYSTERY) {
            location.addProperty("gametype", type.getId());
            location.addProperty("mode", "MURDER_CLASSIC");
            String mapName = activeMapName.get();
            if (!mapName.isEmpty() && !"none".equals(mapName)) {
                location.addProperty("map", mapName);
            }
        }
        sendMessage.accept(location.toString());
    }
}
