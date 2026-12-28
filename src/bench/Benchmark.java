package bench;

import client.TaskClient;
import common.AgentConnection;
import common.Payload;
import common.Protocol;
import common.TaggedConnection;
import common.TaskGraph;
import common.Wire;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Avaliacao de desempenho. Precisa do servidor, do relay e de tres agent.jar
 * ja a correr: ver bench.sh. Salvo indicacao em contrario, usa agentes
 * simulados, que respondem logo.
 */
public class Benchmark {
    private static final int SECONDS = 4;
    private static final int AGENT_CAPACITY = 8;
    private static final int RELAY_PORT = 30000;

    private final String host;
    private final int port;
    private final TaskClient admin;
    private int lastUser = 0;

    private Benchmark(String host, int port) throws Exception {
        this.host = host;
        this.port = port;
        this.admin = new TaskClient(host, port);
        admin.login("admin", "admin");
    }

    /** Argumentos: [host [porto]] */
    public static void main(String[] args) throws Exception {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 12345;
        System.out.println("Processadores: " + Runtime.getRuntime().availableProcessors()
                + ", Java " + System.getProperty("java.version"));
        Benchmark b = new Benchmark(host, port);
        b.agentAlone();
        int[] simulated = new int[3];
        for (int i = 0; i < 3; i++)
            simulated[i] = SimulatedAgent.start(AGENT_CAPACITY, 0);
        b.admin.addAgent("A", "localhost", simulated[0], AGENT_CAPACITY);
        b.admin.addAgent("B", "localhost", simulated[1], AGENT_CAPACITY);
        b.admin.addAgent("C", "localhost", simulated[2], AGENT_CAPACITY);
        b.workloads();
        b.scalability();
        b.connections();
        b.robustness();
        for (int p : simulated)
            b.admin.removeAgent("localhost", p);
        b.locality(simulated[0], simulated[1]);
        System.exit(0);
    }

    // ------------------------------------------------------------ cenarios

    /** Chama um agent.jar diretamente, sem servidor pelo meio. */
    private void agentAlone() throws Exception {
        title("0. agent.jar sozinho: 3000 RPCs seguidos com 1 string");
        AgentConnection agent = new AgentConnection("localhost", 20001);
        List<Long> times = new ArrayList<>();
        int stalls = 0;
        for (int i = 0; i < 3000; i++) {
            long before = System.nanoTime();
            agent.call(List.of("ola"));
            long time = System.nanoTime() - before;
            times.add(time);
            if (time > 30_000_000)
                stalls++;
        }
        agent.close();
        Collections.sort(times);
        System.out.println(String.format("   p50 %.2f ms, p99 %.2f ms, mais de 30 ms: %.1f%%",
                times.get(1500) / 1e6, times.get(2970) / 1e6, stalls / 30.0));
    }

    private void workloads() throws Exception {
        title("1. Cargas diferentes (8 clientes)");
        header("carga");
        List<TaskClient> clients = clients(8);
        TaskGraph single = chain(1);
        TaskGraph diamond = diamond("A", "B", "C", "A");
        TaskGraph wide = wide(16);
        List<String> small = List.of("ola");
        List<String> big = data(1_000_000);
        row("1 etapa", Load.run(clients, 1, SECONDS, c -> c.submit(single, small, null)));
        row("4 etapas (enunciado)", Load.run(clients, 1, SECONDS, c -> c.submit(diamond, small, null)));
        row("18 etapas, 16 paralelas", Load.run(clients, 1, SECONDS, c -> c.submit(wide, small, null)));
        row("4 etapas, 1 MB", Load.run(clients, 1, SECONDS, c -> c.submit(diamond, big, null)));
        row("so consultas de estado", Load.run(clients, 1, SECONDS, c -> c.status()));
        row("mistura: tarefa + estado", Load.run(clients, 1, SECONDS, c -> {
            c.submit(diamond, small, null);
            c.status();
        }));
        // os mesmos 4 passos, mas com o programa dos docentes
        admin.addAgent("jarA", "localhost", 20001, AGENT_CAPACITY);
        admin.addAgent("jarB", "localhost", 20002, AGENT_CAPACITY);
        admin.addAgent("jarC", "localhost", 20003, AGENT_CAPACITY);
        TaskGraph real = diamond("jarA", "jarB", "jarC", "jarA");
        row("4 etapas com agent.jar", Load.run(clients, 1, SECONDS, c -> c.submit(real, small, null)));
        for (int p = 20001; p <= 20003; p++)
            admin.removeAgent("localhost", p);
        close(clients);
    }

    private void scalability() throws Exception {
        TaskGraph diamond = diamond("A", "B", "C", "A");
        title("2a. Escalabilidade: 4 etapas, agentes sem tempo de processamento");
        header("clientes");
        for (int n = 1; n <= 64; n *= 2) {
            List<TaskClient> clients = clients(n);
            row("" + n, Load.run(clients, 1, SECONDS, c -> c.submit(diamond, List.of("ola"), null)));
            close(clients);
        }

        int slow = SimulatedAgent.start(AGENT_CAPACITY, 10);
        admin.addAgent("L", "localhost", slow, AGENT_CAPACITY);
        TaskGraph slowDiamond = diamond("L", "L", "L", "L");
        title("2b. Escalabilidade: 4 etapas de 10 ms, um agente com N=" + AGENT_CAPACITY);
        header("clientes");
        for (int n = 1; n <= 64; n *= 2) {
            List<TaskClient> clients = clients(n);
            row("" + n, Load.run(clients, 1, SECONDS, c -> c.submit(slowDiamond, List.of(), null)));
            close(clients);
        }
        admin.removeAgent("localhost", slow);
    }

    private void connections() throws Exception {
        title("3. Cliente multi-threaded: 16 threads no total");
        header("ligacoes");
        TaskGraph diamond = diamond("A", "B", "C", "A");
        for (int n : new int[]{1, 4, 16}) {
            List<TaskClient> clients = clients(n);
            row(n + " x " + 16 / n + " threads",
                    Load.run(clients, 16 / n, SECONDS, c -> c.submit(diamond, List.of("ola"), null)));
            close(clients);
        }
    }

    private void robustness() throws Exception {
        title("4. Robustez: 8 clientes normais, com 4 clientes pesados ao lado");
        header("clientes pesados");
        TaskGraph diamond = diamond("A", "B", "C", "A");
        List<TaskClient> clients = clients(8);
        Load.Operation operation = c -> c.submit(diamond, List.of("ola"), null);
        row("nenhum", Load.run(clients, 1, 2 * SECONDS, operation));
        for (boolean reads : new boolean[]{true, false}) {
            List<HeavyClient> heavy = new ArrayList<>();
            for (int i = 0; i < 4; i++)
                heavy.add(new HeavyClient(newUser(), reads));
            row(reads ? "leem as respostas" : "nao leem", Load.run(clients, 1, 2 * SECONDS, operation));
            int disconnected = 0;
            for (HeavyClient h : heavy)
                if (h.finish())
                    disconnected++;
            System.out.println("   desligados pelo servidor: " + disconnected + " de 4");
        }
        close(clients);
    }

    private void locality(int agentA, int agentB) throws Exception {
        title("5. Localidade: cadeia de 8 etapas, 1 cliente");
        Network network = new Network(125);   // 1 Gbit/s
        int tunnelA = network.tunnel(agentA);
        int tunnelB = network.tunnel(agentB);

        admin.addAgent("A", "localhost", agentA, 2);
        admin.addAgent("B", "localhost", agentB, 2);
        localityRows("mesma maquina, sem relay");
        admin.removeAgent("localhost", agentA);
        admin.removeAgent("localhost", agentB);

        admin.addAgent("A", "localhost", tunnelA, 2);
        admin.addAgent("B", "localhost", tunnelB, 2);
        localityRows("rede simulada de 1 Gbit/s, sem relay");
        admin.removeAgent("localhost", tunnelA);
        admin.removeAgent("localhost", tunnelB);

        admin.addRelay("localhost", RELAY_PORT);
        admin.addAgent("A", "localhost", agentA, 2);
        admin.addAgent("B", "localhost", agentB, 2);
        localityRows("mesma maquina, com relay");
        admin.removeAgent("localhost", agentA);
        admin.removeAgent("localhost", agentB);

        admin.addRelay("127.0.0.1", network.tunnel(RELAY_PORT));
        admin.addAgent("A", "127.0.0.1", agentA, 2);
        admin.addAgent("B", "127.0.0.1", agentB, 2);
        localityRows("rede simulada de 1 Gbit/s, com relay");
    }

    private void localityRows(String name) throws Exception {
        System.out.println("   " + name);
        header("dados");
        List<TaskClient> clients = clients(1);
        TaskGraph chain = chain(8);
        for (int size : new int[]{1_000, 100_000, 1_000_000, 5_000_000}) {
            List<String> input = data(size);
            row(size / 1000 + " KB", Load.run(clients, 1, SECONDS, c -> c.submit(chain, input, null)));
        }
        close(clients);
    }

    // ------------------------------------------------------ cliente pesado

    /** Submete 200 KB a cada 10 ms sem esperar. Pode ou nao ler as respostas. */
    private class HeavyClient {
        private final TaggedConnection conn;
        private final Thread writer;
        private final boolean[] failed = new boolean[1];

        HeavyClient(String user, boolean reads) throws Exception {
            conn = new TaggedConnection(new Socket(host, port));
            conn.send(1, Protocol.LOGIN, Payload.write(out -> {
                out.writeUTF(user);
                out.writeUTF("x");
            }));
            conn.receive();
            byte[] submit = Payload.write(out -> {
                chain(1).serialize(out);
                Wire.writeStrList(out, data(200_000));
            });
            writer = new Thread(() -> {
                try {
                    for (int tag = 2; tag < 2 * SECONDS * 100; tag++) {
                        conn.send(tag, Protocol.SUBMIT, submit);
                        Thread.sleep(10);
                    }
                } catch (IOException | InterruptedException e) {
                    failed[0] = true;
                }
            });
            writer.start();
            if (reads)
                new Thread(() -> {
                    try {
                        while (true)
                            conn.receive();
                    } catch (IOException e) {
                        // fim
                    }
                }).start();
        }

        /** Verdade se o servidor o tiver desligado. */
        boolean finish() throws Exception {
            writer.join();
            conn.close();
            return failed[0];
        }
    }

    // ------------------------------------------------------------ ajudantes

    private String newUser() throws Exception {
        String name = "bench" + System.nanoTime() + "-" + ++lastUser;
        try (TaskClient c = new TaskClient(host, port)) {
            c.register(name, "x", "UMinho");
        }
        return name;
    }

    private List<TaskClient> clients(int n) throws Exception {
        List<TaskClient> clients = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            TaskClient c = new TaskClient(host, port);
            c.login(newUser(), "x");
            clients.add(c);
        }
        return clients;
    }

    private static void close(List<TaskClient> clients) throws IOException {
        for (TaskClient c : clients)
            c.close();
    }

    /** Etapas em sequencia: A, B, A, B, ... */
    private static TaskGraph chain(int steps) {
        TaskGraph g = new TaskGraph();
        g.addNode("A");
        for (int i = 1; i < steps; i++)
            g.addNode(i % 2 == 0 ? "A" : "B", i - 1);
        return g;
    }

    private static TaskGraph diamond(String t1, String t2, String t3, String t4) {
        TaskGraph g = new TaskGraph();
        int a = g.addNode(t1);
        int b = g.addNode(t2, a);
        int c = g.addNode(t3, a);
        g.addNode(t4, b, c);
        return g;
    }

    /** Uma entrada, varias etapas em paralelo e uma saida. */
    private static TaskGraph wide(int parallel) {
        TaskGraph g = new TaskGraph();
        g.addNode("A");
        int[] middle = new int[parallel];
        for (int i = 0; i < parallel; i++)
            middle[i] = g.addNode(i % 2 == 0 ? "B" : "C", 0);
        g.addNode("A", middle);
        return g;
    }

    /** Strings de 1000 caracteres, ate perfazer este tamanho. */
    private static List<String> data(int bytes) {
        List<String> list = new ArrayList<>();
        for (int i = 0; i < bytes / 1000; i++)
            list.add("x".repeat(1000));
        return list;
    }

    private static void title(String text) {
        System.out.println();
        System.out.println(text);
    }

    private static void header(String first) {
        System.out.println(String.format("   %-26s %10s %10s %10s %10s", first, "tarefas/s", "media ms", "p50 ms", "p99 ms"));
    }

    private static void row(String name, Load r) {
        System.out.println(String.format("   %-26s %10.1f %10.2f %10.2f %10.2f%s", name, r.perSecond, r.mean, r.p50, r.p99,
                r.errors > 0 ? "   erros: " + r.errors : ""));
    }
}