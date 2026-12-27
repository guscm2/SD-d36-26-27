package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/** Uma mensagem: tag, tipo e conteudo ja serializado. */
public class Frame {
    public static final int MAX_PAYLOAD = 16 * 1024 * 1024;

    public final int tag;
    public final byte type;
    public final byte[] payload;

    public Frame(int tag, byte type, byte[] payload) {
        if (payload.length > MAX_PAYLOAD)
            throw new IllegalArgumentException("payload too large: " + payload.length);
        this.tag = tag;
        this.type = type;
        this.payload = payload;
    }

    public void serialize(DataOutputStream out) throws IOException {
        // tudo num so array, para seguir num unico write
        byte[] bytes = new byte[9 + payload.length];
        putInt(bytes, 0, tag);
        bytes[4] = type;
        putInt(bytes, 5, payload.length);
        for (int i = 0; i < payload.length; i++)
            bytes[9 + i] = payload[i];
        out.write(bytes);
    }

    // big-endian, como o writeInt
    private static void putInt(byte[] bytes, int pos, int value) {
        bytes[pos] = (byte) (value >> 24);
        bytes[pos + 1] = (byte) (value >> 16);
        bytes[pos + 2] = (byte) (value >> 8);
        bytes[pos + 3] = (byte) value;
    }

    public static Frame deserialize(DataInputStream in) throws IOException {
        int tag = in.readInt();
        byte type = in.readByte();
        int length = in.readInt();
        // validar antes de alocar
        if (length < 0 || length > MAX_PAYLOAD)
            throw new IOException("invalid payload length: " + length);
        byte[] payload = new byte[length];
        in.readFully(payload);
        return new Frame(tag, type, payload);
    }
}