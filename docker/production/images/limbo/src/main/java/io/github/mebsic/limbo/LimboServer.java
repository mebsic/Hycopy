package io.github.mebsic.limbo;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class LimboServer {
    private static final int PROTOCOL = 47;
    private static final int PLAYER_ENTITY_ID = 1;
    private static final int SURVIVAL_GAME_MODE = 0;
    private static final long FROZEN_MIDNIGHT = -18_000L;
    private static final int SKIN_PARTS_METADATA_INDEX = 10;
    private static final int METADATA_TERMINATOR = 0x7f;
    private static final int PORT = 25565;
    private static final int VIEW_DISTANCE = 3;
    private static final int MIN_PLAYER_CAPACITY = 100;
    private static final int FIRST_CAPACITY_INCREASE = 90;
    private static final int PLAYER_CAPACITY_STEP = 5;
    private static final int TIMEOUT_MILLIS = 30_000;
    private static final String ACTIVITY_CHANNEL = "hycopy:activity";
    private static final double SPAWN_POSITION_TOLERANCE = 0.03125;
    private static final double MOVEMENT_THRESHOLD = 0.05;
    private static final long MOVEMENT_REPORT_INTERVAL = TimeUnit.SECONDS.toNanos(1);
    private static final System.Logger LOGGER = System.getLogger(LimboServer.class.getName());

    private final AnvilWorld world;
    private final AtomicInteger players = new AtomicInteger();

    private LimboServer(AnvilWorld world) {
        this.world = world;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 6) {
            throw new IllegalArgumentException("Expected a Minecraft 1.8 world directory and a saved spawn");
        }
        AnvilWorld.Spawn spawn = new AnvilWorld.Spawn(Double.parseDouble(args[1]), Double.parseDouble(args[2]),
                Double.parseDouble(args[3]), Float.parseFloat(args[4]), Float.parseFloat(args[5]));
        new LimboServer(new AnvilWorld(Path.of(args[0]), spawn)).listen();
    }

    private static int playerCapacity(int online) {
        if (online < FIRST_CAPACITY_INCREASE) {
            return MIN_PLAYER_CAPACITY;
        }
        int steps = (online - FIRST_CAPACITY_INCREASE) / PLAYER_CAPACITY_STEP + 1;
        return MIN_PLAYER_CAPACITY + steps * PLAYER_CAPACITY_STEP;
    }

    private void listen() throws IOException {
        try (ServerSocket server = new ServerSocket(PORT)) {
            LOGGER.log(System.Logger.Level.INFO, "Limbo listening on port {0}", PORT);
            while (true) {
                Socket socket = server.accept();
                Thread.startVirtualThread(() -> handle(socket));
            }
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            socket.setTcpNoDelay(true);
            socket.setSoTimeout(TIMEOUT_MILLIS);
            new Session(socket).run();
        } catch (EOFException | SocketTimeoutException ignored) {
        } catch (IOException error) {
            LOGGER.log(System.Logger.Level.DEBUG, "Limbo session closed: {0}", error.getMessage());
        }
    }

    private final class Session {
        private final Socket socket;
        private final DataInputStream in;
        private final DataOutputStream out;
        private final Set<AnvilWorld.ChunkPos> loaded = new HashSet<>();
        private AnvilWorld.ChunkPos center;
        private boolean awaitingSpawnPosition;
        private double lastMovementX;
        private double lastMovementZ;
        private double lastPlayerY;
        private long lastMovementReport = System.nanoTime() - MOVEMENT_REPORT_INTERVAL;
        private volatile long lastKeepAliveReply;
        private volatile int keepAliveId;

        private Session(Socket socket) throws IOException {
            this.socket = socket;
            in = new DataInputStream(new BufferedInputStream(socket.getInputStream()));
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        }

        private void run() throws IOException {
            DataInputStream handshake = Packets.read(in);
            if (Packets.readVarInt(handshake) != 0) {
                return;
            }
            int version = Packets.readVarInt(handshake);
            String host = Packets.readString(handshake, 32_767);
            handshake.readUnsignedShort();
            int nextState = Packets.readVarInt(handshake);
            switch (nextState) {
                case 1 -> status();
                case 2 -> login(version, host);
                default -> { }
            }
        }

        private void status() throws IOException {
            if (Packets.readVarInt(Packets.read(in)) != 0) {
                return;
            }
            int online = players.get();
            send(0, packet -> Packets.writeString(packet, """
                    {"version":{"name":"1.8.9","protocol":%d},"players":{"max":%d,"online":%d},"description":{"text":"Limbo"}}
                    """.formatted(PROTOCOL, playerCapacity(online), online).strip()));
            DataInputStream ping = Packets.read(in);
            if (Packets.readVarInt(ping) == 1) {
                long payload = ping.readLong();
                send(1, packet -> packet.writeLong(payload));
            }
        }

        private void login(int version, String host) throws IOException {
            DataInputStream start = Packets.read(in);
            if (Packets.readVarInt(start) != 0) {
                return;
            }
            String name = Packets.readString(start, 16);
            UUID uuid = forwardedUuid(host);
            if (version != PROTOCOL || uuid == null || !name.matches("[A-Za-z0-9_]{1,16}")) {
                send(0, packet -> Packets.writeString(packet, "{\"text\":\"Disconnected\",\"color\":\"red\"}"));
                return;
            }
            players.incrementAndGet();
            try {
                send(2, packet -> {
                    Packets.writeString(packet, uuid.toString());
                    Packets.writeString(packet, name);
                });
                joinWorld();
                play();
            } finally {
                players.decrementAndGet();
            }
        }

        private void joinWorld() throws IOException {
            send(0x01, packet -> {
                packet.writeInt(PLAYER_ENTITY_ID);
                packet.writeByte(SURVIVAL_GAME_MODE);
                packet.writeByte(world.dimension.protocolId);
                packet.writeByte(0);
                packet.writeByte(Math.min(255, playerCapacity(players.get())));
                Packets.writeString(packet, "default");
                packet.writeBoolean(false);
            });
            AnvilWorld.Spawn spawn = world.spawn;
            send(0x05, packet -> packet.writeLong(spawn.blockPosition()));
            send(0x03, packet -> {
                packet.writeLong(0);
                packet.writeLong(FROZEN_MIDNIGHT);
            });
            send(0x39, packet -> {
                packet.writeByte(0x01);
                packet.writeFloat(0.05f);
                packet.writeFloat(0.1f);
            });
            send(0x06, packet -> {
                packet.writeFloat(20);
                Packets.writeVarInt(packet, 20);
                packet.writeFloat(5);
            });
            send(0x30, packet -> {
                packet.writeByte(0);
                packet.writeShort(45);
                for (int slot = 0; slot < 45; slot++) {
                    packet.writeShort(-1);
                }
            });
            returnToSpawn();
        }

        private void play() throws IOException {
            lastKeepAliveReply = System.nanoTime();
            Thread keepAlive = Thread.startVirtualThread(this::keepAlive);
            try {
                while (true) {
                    DataInputStream packet = Packets.read(in);
                    switch (Packets.readVarInt(packet)) {
                        case 0x00 -> {
                            if (Packets.readVarInt(packet) == keepAliveId) {
                                lastKeepAliveReply = System.nanoTime();
                            }
                        }
                        case 0x04, 0x06 -> move(packet.readDouble(), packet.readDouble(), packet.readDouble());
                        case 0x07 -> restoreDugBlock(packet);
                        case 0x15 -> applyClientSettings(packet);
                        default -> { }
                    }
                }
            } finally {
                keepAlive.interrupt();
            }
        }

        private void restoreDugBlock(DataInputStream digging) throws IOException {
            int action = Packets.readVarInt(digging);
            if (action != 0 && action != 2) {
                return;
            }
            long position = digging.readLong();
            int x = (int) (position >> 38);
            int y = (int) ((position >>> 26) & 0xfff);
            int z = (int) (position << 38 >> 38);
            AnvilWorld.ChunkPos chunkPos = AnvilWorld.ChunkPos.at(x, z);
            if (y >= 256 || !loaded.contains(chunkPos)) {
                return;
            }
            AnvilWorld.Chunk chunk = world.chunk(chunkPos)
                    .orElseThrow(() -> new IOException("Loaded chunk is missing"));
            send(0x23, packet -> {
                packet.writeLong(position);
                Packets.writeVarInt(packet, chunk.blockState(x, y, z));
            });
        }

        private void applyClientSettings(DataInputStream settings) throws IOException {
            Packets.readString(settings, 64);
            settings.skipNBytes(3);
            int skinParts = settings.readUnsignedByte();
            send(0x1c, packet -> {
                Packets.writeVarInt(packet, PLAYER_ENTITY_ID);
                packet.writeByte(SKIN_PARTS_METADATA_INDEX);
                packet.writeByte(skinParts);
                packet.writeByte(METADATA_TERMINATOR);
            });
        }

        private void keepAlive() {
            try (socket) {
                while (!socket.isClosed()) {
                    Thread.sleep(5_000);
                    if (System.nanoTime() - lastKeepAliveReply >= TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MILLIS)) {
                        return;
                    }
                    int id = ++keepAliveId;
                    send(0x00, packet -> Packets.writeVarInt(packet, id));
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (IOException ignored) {
            }
        }

        private void move(double x, double y, double z) throws IOException {
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                throw new IOException("Invalid player position");
            }
            if (awaitingSpawnPosition) {
                AnvilWorld.Spawn spawn = world.spawn;
                if (Math.abs(x - spawn.x()) < SPAWN_POSITION_TOLERANCE
                        && Math.abs(y - spawn.y()) < SPAWN_POSITION_TOLERANCE
                        && Math.abs(z - spawn.z()) < SPAWN_POSITION_TOLERANCE) {
                    awaitingSpawnPosition = false;
                    lastPlayerY = y;
                }
                return;
            }
            AnvilWorld.ChunkPos next = AnvilWorld.ChunkPos.at(x, z);
            if (y < -16 || y > 512 || Math.abs((long) next.x() - center.x()) > 2
                    || Math.abs((long) next.z() - center.z()) > 2) {
                returnToSpawn();
                return;
            }
            reportMovement(x, y, z);
            if (!next.equals(center)) {
                if (world.chunk(next).isPresent()) {
                    streamChunks(next);
                } else {
                    returnToSpawn();
                }
            }
        }

        private void reportMovement(double x, double y, double z) throws IOException {
            double dx = x - lastMovementX;
            double dz = z - lastMovementZ;
            boolean moved = dx * dx + dz * dz >= MOVEMENT_THRESHOLD * MOVEMENT_THRESHOLD
                    || y - lastPlayerY >= MOVEMENT_THRESHOLD;
            lastPlayerY = y;
            long now = System.nanoTime();
            if (moved && now - lastMovementReport >= MOVEMENT_REPORT_INTERVAL) {
                lastMovementX = x;
                lastMovementZ = z;
                lastMovementReport = now;
                send(0x3f, packet -> Packets.writeString(packet, ACTIVITY_CHANNEL));
            }
        }

        private void returnToSpawn() throws IOException {
            AnvilWorld.Spawn spawn = world.spawn;
            awaitingSpawnPosition = true;
            lastMovementX = spawn.x();
            lastMovementZ = spawn.z();
            streamChunks(spawn.chunk());
            send(0x08, packet -> {
                packet.writeDouble(spawn.x());
                packet.writeDouble(spawn.y());
                packet.writeDouble(spawn.z());
                packet.writeFloat(spawn.yaw());
                packet.writeFloat(spawn.pitch());
                packet.writeByte(0);
            });
        }

        private void streamChunks(AnvilWorld.ChunkPos target) throws IOException {
            if (target.equals(center)) {
                return;
            }
            for (var iterator = loaded.iterator(); iterator.hasNext(); ) {
                AnvilWorld.ChunkPos pos = iterator.next();
                if (Math.abs(pos.x() - target.x()) > VIEW_DISTANCE || Math.abs(pos.z() - target.z()) > VIEW_DISTANCE) {
                    write(pos.unloadPacket());
                    iterator.remove();
                }
            }
            for (int z = target.z() - VIEW_DISTANCE; z <= target.z() + VIEW_DISTANCE; z++) {
                for (int x = target.x() - VIEW_DISTANCE; x <= target.x() + VIEW_DISTANCE; x++) {
                    AnvilWorld.ChunkPos pos = new AnvilWorld.ChunkPos(x, z);
                    if (!loaded.contains(pos)) {
                        var chunk = world.chunk(pos);
                        if (chunk.isPresent()) {
                            synchronized (out) {
                                chunk.get().write(out);
                                out.flush();
                            }
                            loaded.add(pos);
                        }
                    }
                }
            }
            center = target;
        }

        private void send(int id, Packets.Payload payload) throws IOException {
            write(Packets.frame(id, payload));
        }

        private void write(byte[] packet) throws IOException {
            synchronized (out) {
                out.write(packet);
                out.flush();
            }
        }
    }

    private static UUID forwardedUuid(String host) {
        String[] fields = host.split("\0", 4);
        if (fields.length != 4 || fields[2].length() != 32) {
            return null;
        }
        String uuid = fields[2];
        try {
            return UUID.fromString(uuid.substring(0, 8) + "-" + uuid.substring(8, 12) + "-" + uuid.substring(12, 16)
                    + "-" + uuid.substring(16, 20) + "-" + uuid.substring(20));
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }
}
