package client;

import common.Frame;
import common.Protocol;
import common.TaggedConnection;

import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

public class DemultiplexerTest {
    static final int THREADS = 20;

    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
    }

    public static void main(String[] args) throws Exception {
        ServerSocket ss = new ServerSocket(0);

        // recebe todos os pedidos e so depois responde, pela ordem inversa
        Thread servidor = new Thread(() -> {
            try (TaggedConnection c = new TaggedConnection(ss.accept())) {
                Frame[] pedidos = new Frame[THREADS];
                for (int i = 0; i < THREADS; i++)
                    pedidos[i] = c.receive();
                for (int i = THREADS - 1; i >= 0; i--)
                    c.send(pedidos[i].tag, Protocol.BLOCKED, new byte[0]);
                for (int i = THREADS - 1; i >= 0; i--)
                    c.send(pedidos[i].tag, Protocol.RESULT, pedidos[i].payload);
                c.receive();   // o pedido 1000 nunca tem resposta: fecha a ligacao
            } catch (IOException e) {
                e.printStackTrace();
            }
        });
        servidor.start();

        Demultiplexer m = new Demultiplexer(
                new TaggedConnection(new Socket("localhost", ss.getLocalPort())));
        m.start();

        boolean[] certas = new boolean[THREADS];
        Thread[] threads = new Thread[THREADS];
        for (int t = 0; t < THREADS; t++) {
            final int tag = t;
            threads[t] = new Thread(() -> {
                try {
                    m.send(tag, Protocol.SUBMIT, new byte[]{(byte) (tag * 3)});
                    Frame aviso = m.receive(tag);
                    Frame resultado = m.receive(tag);
                    certas[tag] = aviso.type == Protocol.BLOCKED
                            && resultado.type == Protocol.RESULT
                            && resultado.payload[0] == (byte) (tag * 3);
                } catch (IOException | InterruptedException e) {
                    // fica a false
                }
            });
            threads[t].start();
        }

        boolean todas = true;
        for (int t = 0; t < THREADS; t++) {
            threads[t].join(5000);
            todas = todas && certas[t];
        }
        verifica("cada thread recebe as suas respostas, por ordem", todas);

        boolean[] avisada = new boolean[1];
        Thread presa = new Thread(() -> {
            try {
                m.send(1000, Protocol.STATUS, new byte[0]);
                m.receive(1000);
            } catch (IOException e) {
                avisada[0] = true;
            } catch (InterruptedException e) {
                // fica a false
            }
        });
        presa.start();
        presa.join(5000);
        verifica("ligacao fechada acorda quem espera", avisada[0]);

        m.close();
        ss.close();
        System.exit(0);
    }
}