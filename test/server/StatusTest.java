package server;

import client.AgentStatus;
import client.ServiceException;
import client.TaskClient;
import client.UserStatus;
import common.Protocol;
import common.TaskGraph;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

public class StatusTest {
    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
    }

    interface Pedido {
        void run() throws Exception;
    }

    static int codigo(Pedido p) throws Exception {
        try {
            p.run();
            return 0;
        } catch (ServiceException e) {
            return e.code;
        }
    }

    /** Agente nosso: so responde a uma etapa quando o teste deixar. */
    static class AgenteControlado {
        final ServerSocket ss = new ServerSocket(0);
        final Lock lock = new ReentrantLock();
        final Condition cond = lock.newCondition();
        int licencas = 0;

        AgenteControlado(int n) throws IOException {
            for (int i = 0; i < n; i++)
                new Thread(this::serve).start();
        }

        int porto() {
            return ss.getLocalPort();
        }

        void deixa(int etapas) {
            lock.lock();
            try {
                licencas += etapas;
                cond.signalAll();
            } finally {
                lock.unlock();
            }
        }

        void serve() {
            while (true) {
                try (Socket s = ss.accept()) {
                    DataInputStream in = new DataInputStream(s.getInputStream());
                    DataOutputStream out = new DataOutputStream(s.getOutputStream());
                    while (true) {
                        int count = in.readInt();
                        for (int j = 0; j < count; j++) in.readUTF();
                        lock.lock();
                        try {
                            while (licencas == 0) cond.await();
                            licencas--;
                        } finally {
                            lock.unlock();
                        }
                        out.writeInt(0);
                    }
                } catch (IOException e) {
                    if (ss.isClosed()) return;
                } catch (InterruptedException e) {
                    return;
                }
            }
        }
    }

    static TaskGraph cadeia(String... tipos) {
        TaskGraph g = new TaskGraph();
        g.addNode(tipos[0]);
        for (int i = 1; i < tipos.length; i++) g.addNode(tipos[i], i - 1);
        return g;
    }

    /** Um pedido noutra thread; resultado: -1 em curso, 0 correu bem, ou o erro. */
    static class Pendente extends Thread {
        final Pedido pedido;
        volatile int resultado = -1;

        Pendente(Pedido pedido) throws InterruptedException {
            this.pedido = pedido;
            start();
            join(300);   // tempo para o pedido chegar ao servidor
        }

        public void run() {
            try {
                resultado = codigo(pedido);
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        int fim() throws InterruptedException {
            join(5000);
            return resultado;
        }
    }

    static AgentStatus agente(TaskClient admin, int porto) throws Exception {
        for (AgentStatus a : admin.systemStatus().agents)
            if (a.port == porto) return a;
        return null;
    }

    public static void main(String[] args) throws Exception {
        Server server = new Server(0, new Limits(2, 100_000, 200_000));
        new Thread(() -> {
            try {
                server.run();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }).start();
        int porto = server.port();
        TaskClient admin = new TaskClient("localhost", porto);
        admin.login("admin", "admin");
        TaskClient ana = new TaskClient("localhost", porto);
        ana.register("ana", "x", "UMinho");
        ana.login("ana", "x");
        TaskClient bia = new TaskClient("localhost", porto);
        bia.register("bia", "x", "UMinho");
        bia.login("bia", "x");

        // --- estado do cliente
        AgenteControlado a1 = new AgenteControlado(2);
        admin.addAgent("A", "localhost", a1.porto(), 2);
        UserStatus u = ana.status();
        verifica("estado inicial", u.used == 0 && u.userLimit == 100_000 && u.institutionUsed == 0
                && u.institutionLimit == 200_000 && u.tasks.isEmpty());

        Pendente t = new Pendente(() -> ana.submit(cadeia("A", "A", "A"), List.of(), null));
        a1.deixa(1);
        Thread.sleep(300);
        u = ana.status();
        verifica("tarefa a meio", u.tasks.size() == 1 && u.tasks.get(0).stepsDone == 1
                && u.tasks.get(0).stepsTotal == 3 && !u.tasks.get(0).blocked && u.used == 4);
        u = bia.status();
        verifica("outro cliente ve so o que e seu", u.tasks.isEmpty() && u.used == 0 && u.institutionUsed == 4);
        AgentStatus s = agente(admin, a1.porto());
        verifica("estado do agente", s.type.equals("A") && s.capacity == 2 && s.running == 1 && !s.removing);
        a1.deixa(2);
        verifica("tarefa acaba e sai do estado", t.fim() == 0 && ana.status().tasks.isEmpty());
        verifica("agente fica livre", agente(admin, a1.porto()).running == 0);
        verifica("estado do sistema so para o admin", codigo(() -> ana.systemStatus()) == Protocol.NOT_ALLOWED);

        // --- remocao com um RPC em curso, havendo outro agente
        verifica("remover agente desconhecido", codigo(() -> admin.removeAgent("localhost", 1)) == Protocol.UNKNOWN_NAME);
        verifica("so o admin remove", codigo(() -> ana.removeAgent("localhost", a1.porto())) == Protocol.NOT_ALLOWED);
        t = new Pendente(() -> ana.submit(cadeia("A"), List.of(), null));
        AgenteControlado a2 = new AgenteControlado(1);
        admin.addAgent("A", "localhost", a2.porto(), 1);
        Pendente r = new Pendente(() -> admin.removeAgent("localhost", a1.porto()));
        s = agente(admin, a1.porto());
        verifica("remocao espera pelo RPC em curso", r.resultado == -1 && s != null && s.removing && s.running == 1);
        a2.deixa(3);
        boolean outro = true;
        for (int i = 0; i < 3; i++)
            outro = outro && new Pendente(() -> bia.submit(cadeia("A"), List.of(), null)).fim() == 0;
        verifica("etapas novas vao para o outro agente", outro);
        a1.deixa(1);
        verifica("RPC em curso acaba bem", t.fim() == 0);
        verifica("e a remocao completa-se", r.fim() == 0 && agente(admin, a1.porto()) == null);

        // --- remocao do ultimo agente do tipo
        Pendente emCurso = new Pendente(() -> ana.submit(cadeia("A"), List.of(), null));
        Pendente comMais = new Pendente(() -> bia.submit(cadeia("A", "A"), List.of(), null));
        Pendente naFila = new Pendente(() -> ana.submit(cadeia("A"), List.of(), null));
        r = new Pendente(() -> admin.removeAgent("localhost", a2.porto()));
        verifica("sem agentes, as etapas na fila dao erro",
                naFila.fim() == Protocol.NO_AGENT && comMais.fim() == Protocol.NO_AGENT);
        verifica("tarefa nova da erro", codigo(() -> ana.submit(cadeia("A"), List.of(), null)) == Protocol.NO_AGENT);
        a2.deixa(1);
        verifica("a que ja corria acaba", emCurso.fim() == 0 && r.fim() == 0);

        // --- agente livre, voltar a registar, e agente em baixo
        admin.addAgent("A", "localhost", a1.porto(), 2);
        a1.deixa(1);
        verifica("voltar a registar o mesmo agente",
                new Pendente(() -> ana.submit(cadeia("A"), List.of(), null)).fim() == 0);
        verifica("remover um agente livre", new Pendente(() -> admin.removeAgent("localhost", a1.porto())).fim() == 0);

        // --- agentes a entrar e a sair durante a carga
        AgenteControlado fixo = new AgenteControlado(2);
        AgenteControlado movel = new AgenteControlado(4);
        fixo.deixa(1_000_000);
        movel.deixa(1_000_000);
        admin.addAgent("A", "localhost", fixo.porto(), 2);
        boolean[] certas = new boolean[10];
        Thread[] threads = new Thread[10];
        for (int i = 0; i < 10; i++) {
            final int id = i;
            threads[i] = new Thread(() -> {
                try {
                    for (int k = 0; k < 1000; k++) ana.submit(cadeia("A", "A"), List.of(), null);
                    certas[id] = true;
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            threads[i].start();
        }
        int trocas = 0;
        while (threads[0].isAlive() && trocas < 1000) {
            admin.addAgent("A", "localhost", movel.porto(), 4);
            Thread.sleep(2);
            admin.removeAgent("localhost", movel.porto());
            trocas++;
        }
        boolean todas = true;
        for (int i = 0; i < 10; i++) {
            threads[i].join(30_000);
            todas = todas && certas[i];
        }
        verifica("10000 tarefas com um agente a entrar e a sair", todas && trocas > 10);
        u = ana.status();
        verifica("nada fica pendurado", u.tasks.isEmpty() && agente(admin, fixo.porto()).running == 0);

        System.exit(0);
    }
}