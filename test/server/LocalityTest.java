package server;

import client.TaskClient;
import common.TaskGraph;
import relay.Relay;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Usa o agent.jar verdadeiro: correr na raiz do projeto, com Java 25.
 * "localhost" e "127.0.0.1" fazem de conta que sao duas maquinas.
 */
public class LocalityTest {
    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
    }

    /** Fica no meio de uma ligacao e conta os bytes que passam. */
    static class Tunel {
        final ServerSocket ss = new ServerSocket(0);
        final int destino;
        final Lock lock = new ReentrantLock();
        final List<Socket> sockets = new ArrayList<>();
        long bytes = 0;

        Tunel(int destino) throws IOException {
            this.destino = destino;
            new Thread(() -> {
                try {
                    while (true) {
                        Socket a = ss.accept();
                        Socket b = new Socket("localhost", destino);
                        a.setTcpNoDelay(true);
                        b.setTcpNoDelay(true);
                        lock.lock();
                        try {
                            sockets.add(a);
                            sockets.add(b);
                        } finally {
                            lock.unlock();
                        }
                        new Thread(() -> copia(a, b)).start();
                        new Thread(() -> copia(b, a)).start();
                    }
                } catch (IOException e) {
                    // fechado
                }
            }).start();
        }

        void copia(Socket de, Socket para) {
            byte[] buffer = new byte[65536];
            try (de; para) {
                InputStream in = de.getInputStream();
                OutputStream out = para.getOutputStream();
                int n;
                while ((n = in.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    lock.lock();
                    try {
                        bytes += n;
                    } finally {
                        lock.unlock();
                    }
                }
            } catch (IOException e) {
                // fechado
            }
        }

        long bytes() {
            lock.lock();
            try {
                return bytes;
            } finally {
                lock.unlock();
            }
        }

        /** Como se a maquina desaparecesse da rede. */
        void corta() throws IOException {
            ss.close();
            lock.lock();
            try {
                for (Socket s : sockets) s.close();
            } finally {
                lock.unlock();
            }
        }
    }

    static Relay relay() throws IOException {
        Relay relay = new Relay(0);
        new Thread(() -> {
            try {
                relay.run();
            } catch (IOException e) {
                // fechado
            }
        }).start();
        return relay;
    }

    static Server servidor(Limits limits) throws IOException {
        Server server = new Server(0, limits);
        new Thread(() -> {
            try {
                server.run();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }).start();
        return server;
    }

    static TaskClient cliente(Server s, String nome) throws Exception {
        TaskClient c = new TaskClient("localhost", s.port());
        if (!nome.equals("admin")) c.register(nome, nome, "UMinho");
        c.login(nome, nome);
        return c;
    }

    static List<String> dados(int strings, int tamanho) {
        List<String> l = new ArrayList<>();
        for (int i = 0; i < strings; i++) l.add("x".repeat(tamanho));
        return l;
    }

    /** 20 threads com grafos aleatorios; devolve quantas correram sempre bem. */
    static int carga(TaskClient c, int porThread, Thread[] threads) throws Exception {
        boolean[] certas = new boolean[threads.length];
        for (int t = 0; t < threads.length; t++) {
            final int id = t;
            threads[t] = new Thread(() -> {
                try {
                    Random rnd = new Random(id);
                    boolean ok = true;
                    for (int i = 0; i < porThread; i++) {
                        TaskGraph g = DagTest.aleatorio(rnd);
                        List<String> input = List.of(id + "-" + i, "ção");
                        ok = ok && c.submit(g, input, null).equals(DagTest.esperado(g, input));
                    }
                    certas[id] = ok;
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            threads[t].start();
        }
        int boas = 0;
        for (int t = 0; t < threads.length; t++) {
            threads[t].join(60_000);
            if (certas[t]) boas++;
        }
        return boas;
    }

    public static void main(String[] args) throws Exception {
        try {
            testa();
        } catch (Exception e) {
            e.printStackTrace();
        }
        for (Process p : DagTest.agentes) p.destroy();
        System.exit(0);
    }

    static void testa() throws Exception {
        DagTest.lancaAgente("A", 20001, 6);
        DagTest.lancaAgente("B", 20002, 6);
        DagTest.lancaAgente("B", 20003, 2);
        DagTest.lancaAgente("C", 20004, 2);
        DagTest.lancaAgente("A", 20005, 2);
        DagTest.lancaAgente("C", 20006, 2);
        Thread.sleep(3000);
        for (Process p : DagTest.agentes)
            if (!p.isAlive()) {
                System.out.println("Um agente nao arrancou. Os portos 20001 a 20006 estao livres?");
                return;
            }

        // --- quanto passa pelo coordenador: cadeia de 8 etapas com 5 MB
        TaskGraph cadeia = new TaskGraph();
        cadeia.addNode("A");
        for (int i = 1; i < 8; i++) cadeia.addNode(i % 2 == 0 ? "A" : "B", i - 1);
        List<String> input = dados(100, 50_000);

        Server sem = servidor(Limits.NONE);
        Tunel ta = new Tunel(20001);
        Tunel tb = new Tunel(20002);
        TaskClient admin = cliente(sem, "admin");
        admin.addAgent("A", "localhost", ta.ss.getLocalPort(), 2);
        admin.addAgent("B", "localhost", tb.ss.getLocalPort(), 2);
        List<String> esperado = DagTest.esperado(cadeia, input);
        TaskClient ana = cliente(sem, "ana");
        boolean certo = ana.submit(cadeia, input, null).equals(esperado);
        long mbSem = (ta.bytes() + tb.bytes()) / 1_000_000;

        Relay r = relay();
        Tunel tr = new Tunel(r.port());
        Server com = servidor(Limits.NONE);
        TaskClient admin2 = cliente(com, "admin");
        admin2.addRelay("localhost", tr.ss.getLocalPort());
        admin2.addAgent("A", "localhost", 20001, 2);
        admin2.addAgent("B", "localhost", 20002, 2);
        TaskClient bia = cliente(com, "bia");
        certo = certo && bia.submit(cadeia, input, null).equals(esperado);
        long mbCom = tr.bytes() / 1_000_000;
        System.out.println("       sem relay: " + mbSem + " MB, com relay: " + mbCom + " MB");
        verifica("resultado igual com e sem relay", certo);
        verifica("so a entrada e a saida passam pelo servidor", mbSem >= 79 && mbCom <= 11);

        // --- duas maquinas (A e B; B e C) e dois agentes diretos
        Server s = servidor(Limits.NONE);
        TaskClient chefe = cliente(s, "admin");
        Relay r1 = relay();
        Relay r2 = relay();
        Tunel t1 = new Tunel(r1.port());
        chefe.addRelay("localhost", t1.ss.getLocalPort());
        chefe.addRelay("127.0.0.1", r2.port());
        chefe.addAgent("A", "localhost", 20001, 2);
        chefe.addAgent("B", "localhost", 20002, 2);
        chefe.addAgent("B", "127.0.0.1", 20003, 2);
        chefe.addAgent("C", "127.0.0.1", 20004, 2);
        chefe.addAgent("A", "127.0.0.2", 20005, 2);
        chefe.addAgent("C", "127.0.0.2", 20006, 2);
        TaskClient rui = cliente(s, "rui");
        verifica("2000 grafos aleatorios em duas maquinas", carga(rui, 100, new Thread[20]) == 20);
        for (int i = 0; i < 20; i++)
            rui.submit(DagTest.losango("A", "B", "B", "C"), List.of("x"), null);
        verifica("os relays nao acumulam dados", r1.stored() + r2.stored() <= 4);

        // --- um cliente que se vai embora a meio
        for (int i = 0; i < 20; i++) {
            TaskClient fugitivo = cliente(s, "f" + i);
            new Thread(() -> {
                try {
                    fugitivo.submit(cadeia, dados(20, 50_000), null);
                } catch (Exception e) {
                    // saiu
                }
            }).start();
            Thread.sleep(5);
            fugitivo.close();
        }
        Thread.sleep(500);
        for (int i = 0; i < 20; i++)
            rui.submit(DagTest.losango("A", "B", "B", "C"), List.of("x"), null);
        verifica("nem com clientes que saem a meio", r1.stored() + r2.stored() <= 4);

        // --- uma maquina desaparece durante a carga
        int antes = rui.status().used;
        int[] boas = new int[1];
        Thread carga = new Thread(() -> {
            try {
                boas[0] = carga(rui, 100, new Thread[20]);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        carga.start();
        Thread.sleep(100);
        boolean aMeio = carga.isAlive();
        t1.corta();
        carga.join();
        verifica("maquina que cai a meio: tarefas acabam certas", aMeio && boas[0] == 20);
        int etapas = 0;
        for (int id = 0; id < 20; id++) {
            Random rnd = new Random(id);
            for (int i = 0; i < 100; i++) etapas += DagTest.aleatorio(rnd).size();
        }
        verifica("etapas repetidas nao pagam outra vez", rui.status().used - antes == etapas);
    }
}