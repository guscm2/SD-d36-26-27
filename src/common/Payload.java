package common;

import java.io.IOException;

/** Passa o conteudo de uma mensagem para byte[] e de volta. */
public class Payload {
    public static final byte[] EMPTY = new byte[0];

    /** O codigo que escreve os campos de uma mensagem. */
    public interface Writer {
        void write(PayloadWriter out) throws IOException;
    }

    public static byte[] write(Writer writer) throws IOException {
        PayloadWriter out = new PayloadWriter();
        writer.write(out);
        return out.toArray();
    }

    public static PayloadReader read(byte[] payload) {
        return new PayloadReader(payload);
    }
}