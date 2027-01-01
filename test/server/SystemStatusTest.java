package server;

import client.SystemStatus;
import client.TaskClient;
import common.Frame;
import common.Payload;
import common.Protocol;
import common.TaggedConnection;
import common.TaskGraph;
import common.Wire;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** Estado do sistema completo e limite de tarefas por acabar. */
public class SystemStatusTest {
    static void verifica(String nome, boolean ok) {
        StatusTest.verifica(nome, ok);
    }

    static SystemStatus.Institution instituicao(SystemStatus s, String nome) {
        for (SystemStatus.Institution i : s.institutions)
            if (i.name.equals(nome)) return i;
        return null;
    }

    static SystemStatus.User utilizador(SystemStatus.Institution i, String nome) {
        for (SystemStatus.User u : i.users)
            if (u.name.equals(nome)) return u;
        return null;
    }

    /** O estado passa a ser atualizado noutras threads: esperar ate 5 s. */
    static boolean semTarefas(TaskClient admin, String inst, String nome) throws Exception {
        for (int i = 0; i < 50; i++) {
            if (utilizador(instituicao(admin.systemStatus(), inst), nome).tasks == 0) return true;
            Thread.sleep(100);
        }
        return false;
    }

    public static void main(String[] args) throws Exception {
        Server server = new Server(0, new Limits(1, 3, 100));   // 3 etapas por janela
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
        ana.register("rui", "x", "UPorto");
        ana.login("ana", "x");

        StatusTest.AgenteControlado agente = new StatusTest.AgenteControlado(1);
        admin.addAgent("A", "localhost", agente.porto(), 1);

        // 4 tarefas: uma no agente, duas na fila e uma sem tokens
        TaskGraph g = new TaskGraph();
        g.addNode("A");
        List<StatusTest.Pendente> tarefas = new ArrayList<>();
        for (int i = 0; i < 4; i++)
            tarefas.add(new StatusTest.Pendente(() -> ana.submit(g, List.of(), null)));
        Thread.sleep(300);
        SystemStatus s = admin.systemStatus();
        SystemStatus.Institution uminho = instituicao(s, "UMinho");
        verifica("limites", s.userLimit == 3 && s.institutionLimit == 100);
        verifica("etapas a espera de agente", s.agents.get(0).running == 1 && s.queues.size() == 1
                && s.queues.get(0).type.equals("A") && s.queues.get(0).waiting == 2);
        verifica("consumo da instituicao", uminho.used == 3 && uminho.blockedSteps == 1);
        verifica("consumo e tarefas do cliente", utilizador(uminho, "ana").used == 3
                && utilizador(uminho, "ana").tasks == 4);
        verifica("outra instituicao a zero", instituicao(s, "UPorto").used == 0
                && utilizador(instituicao(s, "UPorto"), "rui").tasks == 0);

        agente.deixa(1000);
        admin.newUserWindow("ana");
        boolean certas = true;
        for (StatusTest.Pendente t : tarefas)
            certas = certas && t.fim() == 0;
        s = admin.systemStatus();
        uminho = instituicao(s, "UMinho");
        verifica("no fim nada fica em curso", certas && utilizador(uminho, "ana").tasks == 0
                && uminho.blockedSteps == 0 && s.queues.get(0).waiting == 0);

        // --- limite de tarefas por acabar: 100 pedidos de 1 MB, sem tokens
        List<String> grande = new ArrayList<>();
        for (int i = 0; i < 1000; i++) grande.add("x".repeat(1046));
        byte[] pedido = Payload.write(out -> {
            g.serialize(out);
            Wire.writeStrList(out, grande);
        });
        TaggedConnection c = new TaggedConnection(new Socket("localhost", porto));
        c.send(1, Protocol.LOGIN, Payload.write(out -> {
            out.writeUTF("rui");
            out.writeUTF("x");
        }));
        c.receive();
        for (int tag = 2; tag < 5; tag++) {   // gasta os 3 tokens
            c.send(tag, Protocol.SUBMIT, Payload.write(out -> {
                g.serialize(out);
                Wire.writeStrList(out, List.of());
            }));
            c.receive();
        }
        for (int tag = 5; tag < 105; tag++)
            c.send(tag, Protocol.SUBMIT, pedido);
        int aceites = 0;
        int recusadas = 0;
        for (int i = 0; i < 100; i++) {
            Frame f = c.receive();
            if (f.type == Protocol.BLOCKED) aceites++;
            if (f.type == Protocol.ERROR && Payload.read(f.payload).readByte() == Protocol.TOO_MANY_TASKS) recusadas++;
        }
        int esperadas = 4 * Frame.MAX_PAYLOAD / pedido.length;
        verifica("aceita ate 64 MiB e recusa o resto", aceites == esperadas && recusadas == 100 - esperadas);

        // uma janela liberta 3 tarefas, e com elas 3 lugares
        admin.newUserWindow("rui");
        for (int i = 0; i < 6; i++) c.receive();   // RESUMED e RESULT
        for (int tag = 200; tag < 204; tag++)
            c.send(tag, Protocol.SUBMIT, pedido);
        aceites = 0;
        for (int i = 0; i < 4; i++)
            if (c.receive().type == Protocol.BLOCKED) aceites++;
        verifica("tarefas acabadas libertam espaco", aceites == 3);

        c.close();
        verifica("cliente que sai deixa de ter tarefas", semTarefas(admin, "UPorto", "rui"));
        System.exit(0);
    }
}
