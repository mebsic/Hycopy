package io.github.mebsic.limbo;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class Nbt {
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private Nbt() {
    }

    static Compound read(InputStream source) throws IOException {
        byte[] bytes = source.readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) {
            throw new IOException("NBT document is too large");
        }
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(bytes));
        if (in.readUnsignedByte() != 10) {
            throw new IOException("Expected an NBT compound");
        }
        in.readUTF();
        return readCompound(in, 0);
    }

    private static Compound readCompound(DataInputStream in, int depth) throws IOException {
        Map<String, Object> tags = new LinkedHashMap<>();
        int type;
        while ((type = in.readUnsignedByte()) != 0) {
            tags.put(in.readUTF(), readTag(in, type, depth + 1));
        }
        return new Compound(tags);
    }

    private static Object readTag(DataInputStream in, int type, int depth) throws IOException {
        if (depth > 32) {
            throw new IOException("NBT document is too deeply nested");
        }
        return switch (type) {
            case 1 -> in.readByte();
            case 2 -> in.readShort();
            case 3 -> in.readInt();
            case 4 -> in.readLong();
            case 5 -> in.readFloat();
            case 6 -> in.readDouble();
            case 7 -> {
                byte[] value = new byte[count(in, 1)];
                in.readFully(value);
                yield value;
            }
            case 8 -> in.readUTF();
            case 9 -> {
                int elementType = in.readUnsignedByte();
                int length = count(in, 1);
                List<Object> values = new ArrayList<>(length);
                for (int i = 0; i < length; i++) {
                    values.add(readTag(in, elementType, depth + 1));
                }
                yield new TagList(elementType, values);
            }
            case 10 -> readCompound(in, depth);
            case 11 -> {
                int[] value = new int[count(in, Integer.BYTES)];
                for (int i = 0; i < value.length; i++) {
                    value[i] = in.readInt();
                }
                yield value;
            }
            default -> throw new IOException("Unsupported 1.8 NBT tag " + type);
        };
    }

    private static int count(DataInputStream in, int width) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > in.available() / width) {
            throw new IOException("Invalid NBT collection length");
        }
        return count;
    }

    static void write(DataOutputStream out, Compound root) throws IOException {
        out.writeByte(10);
        out.writeUTF("");
        writeTag(out, root);
    }

    private static void writeTag(DataOutputStream out, Object tag) throws IOException {
        switch (tag) {
            case Byte value -> out.writeByte(value);
            case Short value -> out.writeShort(value);
            case Integer value -> out.writeInt(value);
            case Long value -> out.writeLong(value);
            case Float value -> out.writeFloat(value);
            case Double value -> out.writeDouble(value);
            case byte[] value -> {
                out.writeInt(value.length);
                out.write(value);
            }
            case String value -> out.writeUTF(value);
            case TagList value -> {
                out.writeByte(value.type());
                out.writeInt(value.values().size());
                for (Object element : value.values()) {
                    writeTag(out, element);
                }
            }
            case Compound value -> {
                for (var entry : value.tags().entrySet()) {
                    out.writeByte(typeOf(entry.getValue()));
                    out.writeUTF(entry.getKey());
                    writeTag(out, entry.getValue());
                }
                out.writeByte(0);
            }
            case int[] value -> {
                out.writeInt(value.length);
                for (int number : value) {
                    out.writeInt(number);
                }
            }
            default -> throw new IOException("Unsupported 1.8 NBT value");
        }
    }

    private static int typeOf(Object tag) throws IOException {
        return switch (tag) {
            case Byte ignored -> 1;
            case Short ignored -> 2;
            case Integer ignored -> 3;
            case Long ignored -> 4;
            case Float ignored -> 5;
            case Double ignored -> 6;
            case byte[] ignored -> 7;
            case String ignored -> 8;
            case TagList ignored -> 9;
            case Compound ignored -> 10;
            case int[] ignored -> 11;
            default -> throw new IOException("Unsupported 1.8 NBT value");
        };
    }

    record Compound(Map<String, Object> tags) {
        <T> T require(String name, Class<T> type) throws IOException {
            Object value = tags.get(name);
            if (!type.isInstance(value)) {
                throw new IOException("Expected 1.8 NBT tag " + name);
            }
            return type.cast(value);
        }
    }

    record TagList(int type, List<Object> values) {
    }
}
