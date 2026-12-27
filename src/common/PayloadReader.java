package common;

import java.io.IOException;

/** Le de um array o que o PayloadWriter escreveu. */
public class PayloadReader {
    private final byte[] data;
    private int pos = 0;

    public PayloadReader(byte[] data) {
        this.data = data;
    }

    public byte readByte() throws IOException {
        if (pos == data.length)
            throw new IOException("message too short");
        return data[pos++];
    }

    // 0 a 255, sem sinal
    private int next() throws IOException {
        return readByte() & 0xff;
    }

    public int readInt() throws IOException {
        int a = next();
        int b = next();
        int c = next();
        int d = next();
        return (a << 24) | (b << 16) | (c << 8) | d;
    }

    public String readUTF() throws IOException {
        int length = next() << 8;
        length = length | next();
        int end = pos + length;
        if (end > data.length)
            throw new IOException("message too short");
        char[] chars = new char[length];
        int count = 0;
        while (pos < end) {
            int a = next();
            if (a < 0x80)
                chars[count++] = (char) a;
            else if (a < 0xe0)
                chars[count++] = (char) (((a & 0x1f) << 6) | (next() & 0x3f));
            else
                chars[count++] = (char) (((a & 0x0f) << 12) | ((next() & 0x3f) << 6) | (next() & 0x3f));
        }
        if (pos != end)
            throw new IOException("malformed string");
        return new String(chars, 0, count);
    }

    /** Quantos bytes faltam ler. */
    public int remaining() {
        return data.length - pos;
    }
}