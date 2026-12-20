package io.github.mebsic.limbo;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

final class Packets {
    private static final int MAX_INBOUND_PACKET = 64 * 1024;

    private Packets() {
    }

    static DataInputStream read(DataInputStream in) throws IOException {
        int size = readVarInt(in);
        if (size < 1 || size > MAX_INBOUND_PACKET) {
            throw new IOException("Invalid packet length");
        }
        return new DataInputStream(new ByteArrayInputStream(readBytes(in, size)));
    }

    static byte[] frame(int id, Payload payload) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        writeVarInt(out, id);
        payload.write(out);

        ByteArrayOutputStream frame = new ByteArrayOutputStream(bytes.size() + 5);
        writeVarInt(new DataOutputStream(frame), bytes.size());
        bytes.writeTo(frame);
        return frame.toByteArray();
    }

    static int readVarInt(DataInputStream in) throws IOException {
        int value = 0;
        for (int shift = 0; shift < 35; shift += 7) {
            int next = in.readUnsignedByte();
            value |= (next & 0x7f) << shift;
            if ((next & 0x80) == 0) {
                return value;
            }
        }
        throw new IOException("Invalid VarInt");
    }

    static void writeVarInt(DataOutputStream out, int value) throws IOException {
        while ((value & ~0x7f) != 0) {
            out.writeByte((value & 0x7f) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    static String readString(DataInputStream in, int maxBytes) throws IOException {
        int length = readVarInt(in);
        if (length < 0 || length > maxBytes) {
            throw new IOException("Invalid string length");
        }
        return new String(readBytes(in, length), StandardCharsets.UTF_8);
    }

    static void writeString(DataOutputStream out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        writeVarInt(out, bytes.length);
        out.write(bytes);
    }

    static long blockPosition(int x, int y, int z) {
        return ((x & 0x3ffffffL) << 38) | ((y & 0xfffL) << 26) | (z & 0x3ffffffL);
    }

    private static byte[] readBytes(DataInputStream in, int length) throws IOException {
        byte[] bytes = new byte[length];
        try {
            in.readFully(bytes);
        } catch (EOFException error) {
            throw new IOException("Incomplete packet", error);
        }
        return bytes;
    }

    @FunctionalInterface
    interface Payload {
        void write(DataOutputStream out) throws IOException;
    }
}
