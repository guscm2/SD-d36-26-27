package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;

public class FrameTest {
    static int falhas = 0;

    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
        if (!ok) falhas++;
    }

    interface Escrita {
        void escreve(DataOutputStream out) throws IOException;
    }

    interface Leitura {
        boolean le(DataInputStream in) throws IOException;
    }

    /** Escreve numa ponta de um socket e le na outra. */
    static boolean troca(Escrita e, Leitura l) throws IOException {
        try (ServerSocket ss = new ServerSocket(0);
             Socket a = new Socket("localhost", ss.getLocalPort());
             Socket b = ss.accept()) {
            e.escreve(new DataOutputStream(a.getOutputStream()));
            a.shutdownOutput();
            return l.le(new DataInputStream(b.getInputStream()));
        }
    }

    static boolean iguais(Frame a, Frame b) {
        return a.tag == b.tag && a.type == b.type && Arrays.equals(a.payload, b.payload);
    }

    static boolean rejeita(DataInputStream in) {
        try {
            Frame.deserialize(in);
            return false;
        } catch (IOException e) {
            return true;
        }
    }

    // so o cabecalho de uma frame, com o tamanho que quisermos
    static void cabecalho(DataOutputStream out, int tamanho) throws IOException {
        out.writeInt(1);
        out.writeByte(Protocol.OK);
        out.writeInt(tamanho);
    }

    public static void main(String[] args) throws IOException {
        Frame f1 = new Frame(-7, Protocol.SUBMIT, new byte[]{1, 2, 3});
        Frame f2 = new Frame(1_000_000, Protocol.OK, new byte[0]);

        verifica("duas frames seguidas", troca(
                out -> { f1.serialize(out); f2.serialize(out); },
                in -> iguais(f1, Frame.deserialize(in)) && iguais(f2, Frame.deserialize(in))
                        && in.read() == -1));
        verifica("cabecalho legivel com readInt e readByte", troca(
                out -> f1.serialize(out),
                in -> in.readInt() == -7 && in.readByte() == Protocol.SUBMIT && in.readInt() == 3));
        verifica("tamanho negativo", troca(out -> cabecalho(out, -1), in -> rejeita(in)));
        verifica("tamanho acima do maximo",
                troca(out -> cabecalho(out, Frame.MAX_PAYLOAD + 1), in -> rejeita(in)));
        verifica("frame cortada",
                troca(out -> { cabecalho(out, 3); out.writeByte(1); }, in -> rejeita(in)));

        List<String> lista = List.of("ola", "", "ção", "€", "\u0000", "\uD83D\uDE00", "x".repeat(60_000));
        byte[] bytes = Payload.write(out -> Wire.writeStrList(out, lista));
        verifica("lista de strings", lista.equals(Wire.readStrList(Payload.read(bytes))));
        verifica("mesmo formato que o readUTF", troca(out -> out.write(bytes), in -> {
            boolean ok = in.readInt() == lista.size();
            for (String s : lista)
                ok = ok && in.readUTF().equals(s);
            return ok && in.read() == -1;
        }));

        boolean recusada = false;
        try {
            Payload.write(out -> out.writeUTF("x".repeat(65_536)));
        } catch (IOException e) {
            recusada = true;
        }
        verifica("string grande demais recusada", recusada);

        System.out.println(falhas == 0 ? "Tudo certo" : falhas + " falha(s)");
    }
}