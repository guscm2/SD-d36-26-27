package common;

import java.io.IOException;

/** Escreve num array, no mesmo formato do DataOutputStream. */
public class PayloadWriter {
    private byte[] data = new byte[64];
    private int size = 0;

    public void writeByte(int b) {
        if (size == data.length)
            data = copy(2 * size);
        data[size++] = (byte) b;
    }

    // big-endian
    public void writeInt(int v) {
        writeByte(v >> 24);
        writeByte(v >> 16);
        writeByte(v >> 8);
        writeByte(v);
    }

    /** Tamanho em 2 bytes e depois 1 a 3 bytes por caracter. */
    public void writeUTF(String s) throws IOException {
        int start = size;
        writeByte(0);   // lugar do tamanho, preenchido no fim
        writeByte(0);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 1 && c <= 0x7f) {
                writeByte(c);
            } else if (c <= 0x7ff) {
                writeByte(0xc0 | (c >> 6));
                writeByte(0x80 | (c & 0x3f));
            } else {
                writeByte(0xe0 | (c >> 12));
                writeByte(0x80 | ((c >> 6) & 0x3f));
                writeByte(0x80 | (c & 0x3f));
            }
        }
        int length = size - start - 2;
        if (length > 65535)
            throw new IOException("string too long: " + length + " bytes");
        data[start] = (byte) (length >> 8);
        data[start + 1] = (byte) length;
    }

    public byte[] toArray() {
        return copy(size);
    }

    private byte[] copy(int newLength) {
        byte[] to = new byte[newLength];
        for (int i = 0; i < size; i++)
            to[i] = data[i];
        return to;
    }
}