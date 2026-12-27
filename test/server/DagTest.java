package server;

import client.ServiceException;
import client.TaskClient;
import common.Protocol;
import common.TaskGraph;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/** Usa o agent.jar verdadeiro: correr na raiz do projeto, com Java 25. */
public class DagTest {
    static final List<Process> agentes = new ArrayList<>();

    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
    }

    static void lancaAgente(String tipo, int porto, int n) throws Exception {
        agentes.add(new ProcessBuilder("java", "-jar", "agent/agent.jar", tipo, "" + porto, "" + n)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start());
    }

    /** Agente nosso que demora meio segundo por etapa, para medir o paralelismo. */
    static int agenteLento(int n) throws IOException {
        ServerSocket ss = new ServerSocket(0);
        for (int i = 0; i < n; i++)
            new Thread(() -> {
                try {
                    Socket s = ss.accept();
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    DataOutputStream out = new DataOutputStream(s.getOutputStream());
                    while (true) {
                        int count = in.readInt();
                        for (int j = 0; j < count; j++) in.readUTF();
                        Thread.sleep(500);
                        out.writeInt(0);
                    }
                } catch (IOException | InterruptedException e) {
                    // fim
                }
            }).start();
        return ss.getLocalPort();
    }

    /** O grafo do enunciado: A, depois B e C em paralelo, depois A. */
    static TaskGraph losango(String t1, String t2, String t3, String t4) {
        TaskGraph g = new TaskGraph();
        int a = g.addNode(t1);
        int b = g.addNode(t2, a);
        int c = g.addNode(t3, a);
        g.addNode(t4, b, c);
        return g;
    }

    /** O que o servidor deve responder, calculado aqui sem agentes. */
    static List<String> esperado(TaskGraph g, List<String> input) {
        List<List<String>> outputs = new ArrayList<>();
        for (int id = 0; id < g.size(); id++) {
            List<String> in = new ArrayList<>();
            if (id == 0) in.addAll(input);
            for (int dep : g.deps(id)) in.addAll(outputs.get(dep));
            List<String> out = new ArrayList<>();
            for (String s : in) out.add(s + "->" + g.type(id));
            outputs.add(out);
        }
        return outputs.get(g.size() - 1);
    }

    static TaskGraph aleatorio(Random r) {
        while (true) {
            TaskGraph g = new TaskGraph();
            g.addNode("A");
            int n = 1 + r.nextInt(9);
            for (int id = 1; id < n; id++) {
                int d1 = r.nextInt(id);
                int d2 = r.nextInt(id);
                String tipo = "ABC".substring(id % 3, id % 3 + 1);
                if (d1 == d2) g.addNode(tipo, d1);
                else g.addNode(tipo, d1, d2);
            }
            try {
                g.validate();
                return g;
            } catch (IllegalArgumentException e) {
                // tem mais do que uma saida: tentar outro
            }
        }
    }

    public static void main(String[] args) throws Exception {
        lancaAgente("A", 20001, 2);
        lancaAgente("A", 20002, 3);
        lancaAgente("B", 20003, 2);
        lancaAgente("C", 20004, 1);
        Thread.sleep(2000);
        for (Process p : agentes)
            if (!p.isAlive()) {
                System.out.println("Um agente nao arrancou. Os portos 20001 a 20004 estao livres?");
                for (Process q : agentes) q.destroy();
                System.exit(1);
            }

        Server server = new Server(0);
        new Thread(() -> {
            try {
                server.run();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }).start();

        TaskClient admin = new TaskClient("localhost", server.port());
        admin.login("admin", "admin");
        admin.addAgent("A", "localhost", 20001, 2);
        admin.addAgent("A", "localhost", 20002, 3);
        admin.addAgent("B", "localhost", 20003, 2);
        admin.addAgent("C", "localhost", 20004, 1);
        admin.addAgent("L", "localhost", agenteLento(2), 2);

        TaskClient ana = new TaskClient("localhost", server.port());
        ana.register("ana", "segredo", "UMinho");
        ana.login("ana", "segredo");

        List<String> r = ana.submit(losango("A", "B", "C", "A"), List.of("x"), null);
        System.out.println("       resultado: " + r);
        verifica("grafo do enunciado", r.equals(List.of("x->A->B->A", "x->A->C->A")));

        try {
            ana.submit(losango("A", "B", "Z", "A"), List.of("x"), null);
            verifica("falta um tipo a meio do grafo", false);
        } catch (ServiceException e) {
            verifica("falta um tipo a meio do grafo", e.code == Protocol.NO_AGENT);
        }

        // 3 niveis de meio segundo: 1,5 s com o meio em paralelo, 2 s sem
        long inicio = System.currentTimeMillis();
        ana.submit(losango("L", "L", "L", "L"), List.of("x"), null);
        long ms = System.currentTimeMillis() - inicio;
        verifica("etapas independentes em paralelo (" + ms + " ms)", ms >= 1400 && ms < 1900);

        // uma tarefa lenta nao atrasa as outras da mesma ligacao
        Thread lenta = new Thread(() -> {
            try {
                ana.submit(losango("L", "L", "L", "L"), List.of("x"), null);
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        lenta.start();
        Thread.sleep(100);
        ana.submit(losango("A", "B", "C", "A"), List.of("x"), null);
        verifica("tarefa rapida acaba antes da lenta", lenta.isAlive());
        lenta.join();

        // o output cresce em cada etapa ate passar o limite
        TaskGraph enorme = new TaskGraph();
        enorme.addNode("A");
        enorme.addNode("A", 0);
        for (int id = 2; id < 60; id++) enorme.addNode("A", id - 1, id - 2);
        try {
            ana.submit(enorme, List.of("x"), null);
            verifica("tarefa que cresce demais recusada", false);
        } catch (ServiceException e) {
            verifica("tarefa que cresce demais recusada", e.code == Protocol.AGENT_FAILURE);
        }

        // 4 clientes, 5 threads em cada um, grafos aleatorios
        boolean[] certas = new boolean[20];
        Thread[] threads = new Thread[20];
        TaskClient[] clientes = new TaskClient[4];
        for (int c = 0; c < clientes.length; c++) {
            clientes[c] = new TaskClient("localhost", server.port());
            clientes[c].register("cliente" + c, "x", "UMinho");
            clientes[c].login("cliente" + c, "x");
        }
        for (int t = 0; t < threads.length; t++) {
            final int id = t;
            threads[t] = new Thread(() -> {
                try {
                    Random rnd = new Random(id);
                    boolean ok = true;
                    for (int i = 0; i < 50; i++) {
                        TaskGraph g = aleatorio(rnd);
                        List<String> input = List.of(id + "-" + i, "y");
                        ok = ok && clientes[id % 4].submit(g, input, null).equals(esperado(g, input));
                    }
                    certas[id] = ok;
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            threads[t].start();
        }
        boolean todas = true;
        for (int t = 0; t < threads.length; t++) {
            threads[t].join(60_000);
            todas = todas && certas[t];
        }
        verifica("1000 grafos aleatorios de 4 clientes", todas);

        for (Process p : agentes) p.destroy();
        System.exit(0);
    }
}