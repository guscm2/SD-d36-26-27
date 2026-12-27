package server;

import client.ServiceException;
import client.TaskClient;
import common.Protocol;
import common.TaskGraph;

import java.io.IOException;
import java.util.List;

/** Usa o agent.jar verdadeiro: correr na raiz do projeto, com Java 25. */
public class OneStepTest {
    static final int PORTO_AGENTE = 20001;

    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
    }

    interface Pedido {
        void run() throws Exception;
    }

    /** O codigo do erro devolvido pelo servidor, ou 0 se correu bem. */
    static int codigo(Pedido p) throws Exception {
        try {
            p.run();
            return 0;
        } catch (ServiceException e) {
            return e.code;
        }
    }

    static Process lancaAgente() throws Exception {
        Process p = new ProcessBuilder("java", "-jar", "agent/agent.jar", "A", "" + PORTO_AGENTE, "2")
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start();
        Thread.sleep(1500);
        if (!p.isAlive()) {
            System.out.println("O agente nao arrancou. Tens o Java 25 e o agent/agent.jar?");
            System.exit(1);
        }
        return p;
    }

    static TaskGraph grafo(String tipo) {
        TaskGraph g = new TaskGraph();
        g.addNode(tipo);
        return g;
    }

    public static void main(String[] args) throws Exception {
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
        TaskClient ana = new TaskClient("localhost", server.port());
        ana.register("ana", "segredo", "UMinho");
        ana.login("ana", "segredo");

        verifica("sem agentes da erro",
                codigo(() -> ana.submit(grafo("A"), List.of("ola"), null)) == Protocol.NO_AGENT);
        verifica("agente desligado da erro",
                codigo(() -> admin.addAgent("A", "localhost", PORTO_AGENTE, 2)) == Protocol.AGENT_FAILURE);

        Process agente = lancaAgente();
        verifica("so o admin regista agentes",
                codigo(() -> ana.addAgent("A", "localhost", PORTO_AGENTE, 2)) == Protocol.NOT_ALLOWED);
        verifica("registar agente",
                codigo(() -> admin.addAgent("A", "localhost", PORTO_AGENTE, 2)) == 0);
        verifica("agente repetido recusado",
                codigo(() -> admin.addAgent("A", "localhost", PORTO_AGENTE, 2)) == Protocol.NOT_ALLOWED);

        verifica("tarefa de um passo",
                ana.submit(grafo("A"), List.of("ola", "ção"), null).equals(List.of("ola->A", "ção->A")));
        verifica("input vazio", ana.submit(grafo("A"), List.of(), null).isEmpty());
        verifica("tipo sem agente",
                codigo(() -> ana.submit(grafo("B"), List.of("ola"), null)) == Protocol.NO_AGENT);
        verifica("grafo invalido",
                codigo(() -> ana.submit(new TaskGraph(), List.of("ola"), null)) == Protocol.INVALID_GRAPH);
        verifica("string grande demais para o agente",
                codigo(() -> ana.submit(grafo("A"), List.of("x".repeat(65533)), null)) == Protocol.AGENT_FAILURE);
        verifica("maior string possivel",
                ana.submit(grafo("A"), List.of("x".repeat(65532)), null).get(0).length() == 65535);

        // 20 threads a partilhar a ligacao da ana, com um agente que so faz 2 de cada vez
        boolean[] certas = new boolean[20];
        Thread[] threads = new Thread[certas.length];
        for (int t = 0; t < threads.length; t++) {
            final int id = t;
            threads[t] = new Thread(() -> {
                try {
                    boolean ok = true;
                    for (int i = 0; i < 50; i++) {
                        String s = id + "-" + i;
                        ok = ok && ana.submit(grafo("A"), List.of(s), null).equals(List.of(s + "->A"));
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
            threads[t].join(30_000);
            todas = todas && certas[t];
        }
        verifica("1000 tarefas de 20 threads", todas);

        // o agente vai abaixo: a tarefa espera e acaba quando ele voltar
        agente.destroy();
        agente.waitFor();
        boolean[] recuperou = new boolean[1];
        Thread espera = new Thread(() -> {
            try {
                recuperou[0] = ana.submit(grafo("A"), List.of("ola"), null).equals(List.of("ola->A"));
            } catch (Exception e) {
                e.printStackTrace();
            }
        });
        espera.start();
        espera.join(2000);
        verifica("com o agente em baixo, a tarefa espera", espera.isAlive());
        agente = lancaAgente();
        espera.join(10_000);
        verifica("quando o agente volta, a tarefa acaba", recuperou[0]);

        agente.destroy();
        System.exit(0);
    }
}