package io.github.mebsic.limbo;

import java.io.ByteArrayInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

final class AnvilWorld {
    private static final int SECTOR_BYTES = 4096;
    private static final int BLOCKS_PER_SECTION = 4096;
    private static final int LIGHT_BYTES = BLOCKS_PER_SECTION / 2;
    private static final int SECTION_BYTES = BLOCKS_PER_SECTION * 2 + LIGHT_BYTES;
    private static final int CACHE_SIZE = 128;

    private final Path regions;
    private final LinkedHashMap<ChunkPos, Optional<Chunk>> cache = new LinkedHashMap<>(CACHE_SIZE, 0.75f, true);
    final Dimension dimension;
    final Spawn spawn;

    AnvilWorld(Path directory, Spawn spawn) throws IOException {
        dimension = findDimension(directory);
        regions = directory.resolve(dimension.regionDirectory);
        this.spawn = spawn;
        try (InputStream data = new GZIPInputStream(Files.newInputStream(directory.resolve("level.dat")))) {
            Nbt.Compound level = Nbt.read(data).require("Data", Nbt.Compound.class);
            if (level.tags().containsKey("DataVersion")) {
                throw new IOException("Use a world saved by Minecraft 1.8.x");
            }
        }
        if (chunk(spawn.chunk()).isEmpty()) {
            throw new IOException("The spawn chunk is missing in " + regions);
        }
    }

    private static Dimension findDimension(Path directory) throws IOException {
        Dimension found = null;
        for (Dimension candidate : Dimension.values()) {
            if (!Files.isDirectory(directory.resolve(candidate.regionDirectory))) {
                continue;
            }
            if (found != null) {
                throw new IOException("Expected a single published Limbo dimension in " + directory);
            }
            found = candidate;
        }
        if (found == null) {
            throw new IOException("No Limbo region directory found in " + directory);
        }
        return found;
    }

    synchronized Optional<Chunk> chunk(ChunkPos pos) throws IOException {
        Optional<Chunk> chunk = cache.get(pos);
        if (chunk == null) {
            chunk = loadChunk(pos);
            cache.put(pos, chunk);
            if (cache.size() > CACHE_SIZE) {
                cache.pollFirstEntry();
            }
        }
        return chunk;
    }

    private Optional<Chunk> loadChunk(ChunkPos pos) throws IOException {
        Path path = regions.resolve("r." + (pos.x() >> 5) + "." + (pos.z() >> 5) + ".mca");
        if (Files.notExists(path)) {
            return Optional.empty();
        }
        try (RandomAccessFile region = new RandomAccessFile(path.toFile(), "r")) {
            region.seek(4L * ((pos.x() & 31) + 32 * (pos.z() & 31)));
            int location = region.readInt();
            if (location == 0) {
                return Optional.empty();
            }
            long start = (long) (location >>> 8) * SECTOR_BYTES;
            int sectors = location & 0xff;
            if (start < 2L * SECTOR_BYTES || sectors == 0 || start + (long) sectors * SECTOR_BYTES > region.length()) {
                throw new IOException("Invalid chunk sector in " + path);
            }
            region.seek(start);
            int length = region.readInt();
            if (length < 2 || length > sectors * SECTOR_BYTES - Integer.BYTES) {
                throw new IOException("Invalid chunk length in " + path);
            }
            int compression = region.readUnsignedByte();
            byte[] data = new byte[length - 1];
            region.readFully(data);
            try (InputStream input = decompress(data, compression)) {
                Nbt.Compound level = Nbt.read(input).require("Level", Nbt.Compound.class);
                return Optional.of(encodeChunk(pos, level));
            }
        }
    }

    private static InputStream decompress(byte[] data, int compression) throws IOException {
        InputStream input = new ByteArrayInputStream(data);
        return switch (compression) {
            case 1 -> new GZIPInputStream(input);
            case 2 -> new InflaterInputStream(input);
            default -> throw new IOException("Unsupported 1.8 region compression " + compression);
        };
    }

    private Chunk encodeChunk(ChunkPos pos, Nbt.Compound level) throws IOException {
        boolean hasSkyLight = dimension == Dimension.OVERWORLD;
        Section[] sections = new Section[16];
        int mask = 0;
        for (Object entry : level.require("Sections", Nbt.TagList.class).values()) {
            if (!(entry instanceof Nbt.Compound section)) {
                throw new IOException("Invalid chunk section");
            }
            int y = section.require("Y", Byte.class);
            if (y < 0 || y >= sections.length || sections[y] != null) {
                throw new IOException("Invalid chunk section height " + y);
            }
            sections[y] = encodeSection(section, hasSkyLight);
            mask |= 1 << y;
        }
        if (mask == 0) {
            byte[] skyLight = hasSkyLight ? new byte[LIGHT_BYTES] : null;
            if (hasSkyLight) {
                Arrays.fill(skyLight, (byte) 0xff);
            }
            sections[0] = new Section(new byte[BLOCKS_PER_SECTION * 2], new byte[LIGHT_BYTES], skyLight);
            mask = 1;
        }
        byte[] biomes = bytes(level, "Biomes", 256);
        int sectionMask = mask;
        int sectionSize = SECTION_BYTES + (hasSkyLight ? LIGHT_BYTES : 0);
        List<byte[]> packets = new ArrayList<>();
        packets.add(chunkPacket(pos, sectionMask, biomes.length + Integer.bitCount(mask) * sectionSize, out -> {
            for (Section section : sections) {
                if (section != null) {
                    out.write(section.states());
                }
            }
            for (Section section : sections) {
                if (section != null) {
                    out.write(section.blockLight());
                }
            }
            if (hasSkyLight) {
                for (Section section : sections) {
                    if (section != null) {
                        out.write(section.skyLight());
                    }
                }
            }
            out.write(biomes);
        }));
        for (Object entry : level.require("TileEntities", Nbt.TagList.class).values()) {
            if (entry instanceof Nbt.Compound tile) {
                addTilePacket(packets, tile);
            }
        }
        return new Chunk(packets, sections);
    }

    private static Section encodeSection(Nbt.Compound section, boolean hasSkyLight) throws IOException {
        byte[] blockIds = bytes(section, "Blocks", BLOCKS_PER_SECTION);
        byte[] metadata = bytes(section, "Data", LIGHT_BYTES);
        byte[] add = section.tags().containsKey("Add") ? bytes(section, "Add", LIGHT_BYTES) : null;
        byte[] states = new byte[BLOCKS_PER_SECTION * 2];
        for (int i = 0; i < BLOCKS_PER_SECTION; i++) {
            int id = Byte.toUnsignedInt(blockIds[i]);
            if (add != null) {
                id |= nibble(add, i) << 8;
            }
            int state = (id << 4) | nibble(metadata, i);
            states[i * 2] = (byte) state;
            states[i * 2 + 1] = (byte) (state >>> 8);
        }
        byte[] skyLight = hasSkyLight ? bytes(section, "SkyLight", LIGHT_BYTES) : null;
        return new Section(states, bytes(section, "BlockLight", LIGHT_BYTES), skyLight);
    }

    private static int nibble(byte[] data, int index) {
        return (data[index / 2] >>> ((index & 1) * 4)) & 0xf;
    }

    private static byte[] bytes(Nbt.Compound tag, String name, int expected) throws IOException {
        byte[] value = tag.require(name, byte[].class);
        if (value.length != expected) {
            throw new IOException("Invalid length for chunk tag " + name);
        }
        return value;
    }

    private static void addTilePacket(List<byte[]> packets, Nbt.Compound tile) throws IOException {
        String id = tile.require("id", String.class);
        int action = switch (id) {
            case "Beacon" -> 3;
            case "Skull" -> 4;
            case "FlowerPot" -> 5;
            case "Banner" -> 6;
            default -> 0;
        };
        if (action == 0 && !id.equals("Sign")) {
            return;
        }
        long position = Packets.blockPosition(tile.require("x", Integer.class), tile.require("y", Integer.class),
                tile.require("z", Integer.class));
        if (id.equals("Sign")) {
            packets.add(Packets.frame(0x33, out -> {
                out.writeLong(position);
                for (int line = 1; line <= 4; line++) {
                    Packets.writeString(out, tile.require("Text" + line, String.class));
                }
            }));
        } else {
            packets.add(Packets.frame(0x35, out -> {
                out.writeLong(position);
                out.writeByte(action);
                Nbt.write(out, tile);
            }));
        }
    }

    private static byte[] chunkPacket(ChunkPos pos, int mask, int length, Packets.Payload data) throws IOException {
        return Packets.frame(0x21, out -> {
            out.writeInt(pos.x());
            out.writeInt(pos.z());
            out.writeBoolean(true);
            out.writeShort(mask);
            Packets.writeVarInt(out, length);
            data.write(out);
        });
    }

    record ChunkPos(int x, int z) {
        static ChunkPos at(double x, double z) {
            return new ChunkPos((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
        }

        byte[] unloadPacket() throws IOException {
            return chunkPacket(this, 0, 0, out -> {});
        }
    }

    record Spawn(double x, double y, double z, float yaw, float pitch) {
        Spawn {
            if (!(Math.abs(x) <= 30_000_000 && y >= 0 && y <= 256 && Math.abs(z) <= 30_000_000)
                    || !Float.isFinite(yaw) || !Float.isFinite(pitch)) {
                throw new IllegalArgumentException("The saved Limbo spawn is outside the world or has an invalid rotation.");
            }
        }

        ChunkPos chunk() {
            return ChunkPos.at(x, z);
        }

        long blockPosition() {
            return Packets.blockPosition((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        }
    }

    record Chunk(List<byte[]> packets, Section[] sections) {
        void write(DataOutputStream out) throws IOException {
            for (byte[] packet : packets) {
                out.write(packet);
            }
        }

        int blockState(int x, int y, int z) {
            Section section = sections[y >> 4];
            if (section == null) {
                return 0;
            }
            int index = (((y & 15) << 8) | ((z & 15) << 4) | (x & 15)) * 2;
            byte[] states = section.states();
            return Byte.toUnsignedInt(states[index]) | (Byte.toUnsignedInt(states[index + 1]) << 8);
        }
    }

    enum Dimension {
        OVERWORLD(0, "region"),
        NETHER(-1, "DIM-1/region"),
        END(1, "DIM1/region");

        final int protocolId;
        private final String regionDirectory;

        Dimension(int protocolId, String regionDirectory) {
            this.protocolId = protocolId;
            this.regionDirectory = regionDirectory;
        }
    }

    private record Section(byte[] states, byte[] blockLight, byte[] skyLight) {
    }
}
