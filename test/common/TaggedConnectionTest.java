package common;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;

public class TaggedConnectionTest {
    static final int THREADS = 8;
    static final int POR_THREAD = 500;
    static final int WORKERS = 3;

    public static void main(String[] args) throws Exception {
        ServerSocket ss = new ServerSocket(0);   // 0 = um porto livre qualquer

        // servidor de eco: varios workers a ler da mesma ligacao, como no guiao 8
        Thread servidor = new Thread(() -> {
            try {
                TaggedConnection cs = new TaggedConnection(ss.accept());
                for (int w = 0; w < WORKERS; w++)
                    new Thread(() -> {
                        try (cs) {
                            while (true)
                                cs.send(cs.receive());
                        } catch (IOException e) {
                            // o cliente fechou a ligacao
                        }
                    }).start();
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
        servidor.start();

        TaggedConnection c = new TaggedConnection(new Socket("localhost", ss.getLocalPort()));

        // 8 threads a enviar ao mesmo tempo pela mesma ligacao
        Thread[] threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            final int id = t;
            threads[t] = new Thread(() -> {
                try {
                    for (int i = 0; i < POR_THREAD; i++) {
                        int tag = id * POR_THREAD + i;
                        byte[] dados = new byte[tag % 300];
                        Arrays.fill(dados, (byte) tag);
                        c.send(tag, Protocol.SUBMIT, dados);
                    }
                } catch (IOException e) {
                    // a leitura em baixo da pela falha
                }
            });
            threads[t].start();
        }

        // se as frames se misturarem, a leitura pode ficar presa: fecha ao fim de 10 s
        Thread limite = new Thread(() -> {
            try {
                Thread.sleep(10_000);
                c.close();
            } catch (InterruptedException | IOException e) {
                // terminou a tempo
            }
        });
        limite.start();

        // cada tag tem de voltar uma so vez e com os dados certos
        boolean[] vistas = new boolean[THREADS * POR_THREAD];
        boolean ok = true;
        try {
            for (int n = 0; n < vistas.length && ok; n++) {
                Frame f = c.receive();
                ok = f.tag >= 0 && f.tag < vistas.length && !vistas[f.tag]
                        && f.payload.length == f.tag % 300;
                for (int i = 0; ok && i < f.payload.length; i++)
                    ok = f.payload[i] == (byte) f.tag;
                if (ok) vistas[f.tag] = true;
            }
        } catch (IOException e) {
            ok = false;
        }

        limite.interrupt();
        c.close();
        for (Thread t : threads) t.join();
        servidor.join();
        ss.close();

        System.out.println(ok ? "Tudo certo: 4000 frames recebidas" : "FALHOU: frames misturadas");
    }
}