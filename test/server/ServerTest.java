package server;

import client.ServiceException;
import client.TaskClient;
import common.Payload;
import common.Protocol;
import common.TaggedConnection;

import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

public class ServerTest {
    static final Lock lock = new ReentrantLock();
    static int registados = 0;
    static int recusados = 0;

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

    public static void main(String[] args) throws Exception {
        Server server = new Server(0);
        int porto = server.port();
        new Thread(() -> {
            try {
                server.run();
            } catch (IOException e) {
                e.printStackTrace();
            }
        }).start();

        TaskClient ana = new TaskClient("localhost", porto);
        verifica("pedido sem login recusado", codigo(() -> ana.status()) == Protocol.NOT_AUTHENTICATED);
        verifica("registo", codigo(() -> ana.register("ana", "segredo", "UMinho")) == 0);
        verifica("registo nao faz login", codigo(() -> ana.status()) == Protocol.NOT_AUTHENTICATED);
        verifica("nome repetido", codigo(() -> ana.register("ana", "x", "Y")) == Protocol.USER_EXISTS);
        verifica("nome do admin reservado", codigo(() -> ana.register("admin", "x", "Y")) == Protocol.USER_EXISTS);
        verifica("palavra-passe errada", codigo(() -> ana.login("ana", "x")) == Protocol.BAD_CREDENTIALS);
        verifica("utilizador inexistente", codigo(() -> ana.login("rui", "x")) == Protocol.BAD_CREDENTIALS);
        verifica("login", codigo(() -> ana.login("ana", "segredo")) == 0);
        verifica("so para o admin", codigo(() -> ana.systemStatus()) == Protocol.NOT_ALLOWED);

        TaskClient admin = new TaskClient("localhost", porto);
        verifica("login do admin", codigo(() -> admin.login("admin", "admin")) == 0);

        // 50 clientes a registar o mesmo nome ao mesmo tempo
        Thread[] threads = new Thread[50];
        for (int i = 0; i < threads.length; i++) {
            threads[i] = new Thread(() -> {
                try (TaskClient c = new TaskClient("localhost", porto)) {
                    int r = codigo(() -> c.register("bia", "x", "UMinho"));
                    lock.lock();
                    try {
                        if (r == 0) registados++;
                        if (r == Protocol.USER_EXISTS) recusados++;
                    } finally {
                        lock.unlock();
                    }
                } catch (Exception e) {
                    e.printStackTrace();
                }
            });
            threads[i].start();
        }
        for (Thread t : threads) t.join();
        verifica("so um dos 50 fica com o nome", registados == 1 && recusados == 49);

        // um cliente que faz pedidos e nunca le as respostas
        boolean[] desligado = new boolean[1];
        Thread lento = new Thread(() -> {
            try (TaggedConnection c = new TaggedConnection(new Socket("localhost", porto))) {
                while (true)
                    c.send(1, Protocol.STATUS, Payload.EMPTY);
            } catch (IOException e) {
                desligado[0] = true;
            }
        });
        lento.start();
        long inicio = System.currentTimeMillis();
        boolean servidos = true;
        for (int i = 0; i < 100; i++)
            servidos = servidos && codigo(() -> ana.login("ana", "segredo")) == 0;
        verifica("cliente lento nao atrasa os outros", servidos && System.currentTimeMillis() - inicio < 5000);
        lento.join(60_000);
        verifica("cliente lento acaba desligado", desligado[0]);
        verifica("servidor continua a responder", codigo(() -> ana.login("ana", "segredo")) == 0);

        ana.close();
        admin.close();
        System.exit(0);
    }
}