package server;

import client.ServiceException;
import client.TaskClient;
import client.TaskListener;
import common.Protocol;
import common.TaskGraph;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

public class TokenTest {
    static final Lock lock = new ReentrantLock();
    static int executadas = 0;   // etapas que chegaram ao agente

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

    static int executadas() {
        lock.lock();
        try {
            return executadas;
        } finally {
            lock.unlock();
        }
    }

    /** Agente nosso: devolve lista vazia e conta quantas etapas executou. */
    static int agente(int n) throws IOException {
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
                        lock.lock();
                        try {
                            executadas++;
                        } finally {
                            lock.unlock();
                        }
                        out.writeInt(0);
                    }
                } catch (IOException e) {
                    // fim
                }
            }).start();
        return ss.getLocalPort();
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

    static TaskClient admin(Server s, int portoAgente, int n) throws Exception {
        TaskClient admin = new TaskClient("localhost", s.port());
        admin.login("admin", "admin");
        admin.addAgent("A", "localhost", portoAgente, n);
        return admin;
    }

    static TaskClient cliente(Server s, String nome, String instituicao) throws Exception {
        TaskClient c = new TaskClient("localhost", s.port());
        c.register(nome, "x", instituicao);
        c.login(nome, "x");
        return c;
    }

    static TaskGraph cadeia(int etapas) {
        TaskGraph g = new TaskGraph();
        g.addNode("A");
        for (int i = 1; i < etapas; i++) g.addNode("A", i - 1);
        return g;
    }

    /** Uma tarefa a correr noutra thread, que regista os avisos recebidos. */
    static class Tarefa extends Thread implements TaskListener {
        final TaskClient cliente;
        final TaskGraph grafo;
        volatile String avisos = "";
        volatile boolean acabou = false;

        Tarefa(TaskClient cliente, TaskGraph grafo) {
            this.cliente = cliente;
            this.grafo = grafo;
            start();
        }

        public void blocked() { avisos += "B"; }
        public void resumed() { avisos += "R"; }

        public void run() {
            try {
                cliente.submit(grafo, List.of(), this);
                acabou = true;
            } catch (Exception e) {
                e.printStackTrace();
            }
        }

        boolean bloqueada() throws InterruptedException {
            join(400);
            return !acabou && avisos.endsWith("B");
        }

        boolean terminada(String esperados) throws InterruptedException {
            join(5000);
            return acabou && avisos.equals(esperados);
        }
    }

    public static void main(String[] args) throws Exception {
        Server caro = servidor(new Limits(10, 5, 100));
        admin(caro, agente(1), 1);
        TaskClient eva = cliente(caro, "eva", "UMinho");
        verifica("T maior do que LC recusado",
                codigo(() -> eva.submit(cadeia(1), List.of(), null)) == Protocol.COST_EXCEEDS_LIMIT);

        // cada etapa gasta 1; 5 por cliente e 8 por instituicao
        Server s = servidor(new Limits(1, 5, 8));
        TaskClient admin = admin(s, agente(4), 4);
        TaskClient ana = cliente(s, "ana", "UMinho");
        TaskClient bia = cliente(s, "bia", "UMinho");
        TaskClient rui = cliente(s, "rui", "UPorto");

        int antes = executadas();
        Tarefa t = new Tarefa(ana, cadeia(7));
        verifica("bloqueia no limite do cliente", t.bloqueada() && executadas() - antes == 5);
        admin.newUserWindow("ana");
        verifica("nova janela do cliente retoma a tarefa", t.terminada("BR"));

        // a UMinho ja gastou 7 em 8
        t = new Tarefa(bia, cadeia(3));
        verifica("bloqueia no limite da instituicao", t.bloqueada());
        admin.newUserWindow("bia");
        verifica("janela do cliente nao chega", t.bloqueada());
        verifica("outra instituicao nao e afetada", new Tarefa(rui, cadeia(5)).terminada(""));
        admin.newInstitutionWindow("UMinho");
        verifica("nova janela da instituicao retoma", t.terminada("BR"));

        // sobra 1 token ao rui: gasta-o na entrada, e as duas etapas do meio bloqueiam
        admin.newUserWindow("rui");
        admin.newInstitutionWindow("UPorto");
        verifica("gastar 4 de 5", new Tarefa(rui, cadeia(4)).terminada(""));
        TaskGraph losango = new TaskGraph();
        losango.addNode("A");
        losango.addNode("A", 0);
        losango.addNode("A", 0);
        losango.addNode("A", 1, 2);
        t = new Tarefa(rui, losango);
        boolean bloqueou = t.bloqueada();
        admin.newUserWindow("rui");
        verifica("duas etapas bloqueadas, um so aviso", bloqueou && t.terminada("BR"));

        verifica("utilizador desconhecido", codigo(() -> admin.newUserWindow("ze")) == Protocol.UNKNOWN_NAME);
        verifica("instituicao desconhecida", codigo(() -> admin.newInstitutionWindow("X")) == Protocol.UNKNOWN_NAME);
        verifica("so o admin abre janelas", codigo(() -> ana.newUserWindow("ana")) == Protocol.NOT_ALLOWED);

        // 5 clientes com 20 threads cada a disputar 500 tokens da instituicao
        Server cheio = servidor(new Limits(1, 100_000, 500));
        TaskClient chefe = admin(cheio, agente(8), 8);
        Thread[] threads = new Thread[100];
        TaskClient[] clientes = new TaskClient[5];
        for (int c = 0; c < 5; c++) clientes[c] = cliente(cheio, "c" + c, "UMinho");
        antes = executadas();
        for (int i = 0; i < threads.length; i++) {
            TaskClient c = clientes[i % 5];
            threads[i] = new Thread(() -> {
                try {
                    for (int k = 0; k < 20; k++) c.submit(cadeia(1), List.of(), null);
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            threads[i].start();
        }
        boolean exato = true;
        for (int janela = 1; janela <= 4; janela++) {
            Thread.sleep(1000);
            exato = exato && executadas() - antes == 500 * janela;
            chefe.newInstitutionWindow("UMinho");
        }
        for (Thread x : threads) x.join(5000);
        verifica("nunca passa do limite, com 100 threads", exato && executadas() - antes == 2000);

        System.exit(0);
    }
}