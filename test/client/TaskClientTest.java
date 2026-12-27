package client;

import common.Frame;
import common.Payload;
import common.Protocol;
import common.TaggedConnection;
import common.TaskGraph;
import common.Wire;

import common.PayloadReader;
import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

public class TaskClientTest {
    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
    }

    // servidor a fingir: respostas fixas, so para testar o cliente
    static void responde(TaggedConnection c, Frame f) throws IOException {
        PayloadReader in = Payload.read(f.payload);
        switch (f.type) {
            case Protocol.REGISTER: {
                boolean certo = in.readUTF().equals("ana")
                        && in.readUTF().equals("segredo")
                        && in.readUTF().equals("UMinho")
                        && in.remaining() == 0;
                if (certo)
                    c.send(f.tag, Protocol.OK, Payload.EMPTY);
                else
                    erro(c, f.tag, Protocol.USER_EXISTS, "campos errados");
                break;
            }
            case Protocol.LOGIN: {
                in.readUTF();
                if (in.readUTF().equals("segredo"))
                    c.send(f.tag, Protocol.OK, Payload.EMPTY);
                else
                    erro(c, f.tag, Protocol.BAD_CREDENTIALS, "wrong name or password");
                break;
            }
            case Protocol.SUBMIT: {
                TaskGraph.deserialize(in);
                List<String> input = Wire.readStrList(in);
                c.send(f.tag, Protocol.BLOCKED, Payload.EMPTY);
                c.send(f.tag, Protocol.RESUMED, Payload.EMPTY);
                c.send(f.tag, Protocol.RESULT, Payload.write(out -> Wire.writeStrList(out, input)));
                break;
            }
            case Protocol.STATUS: {
                c.send(f.tag, Protocol.STATUS_REPLY, Payload.write(out -> {
                    out.writeInt(5);
                    out.writeInt(100);
                    out.writeInt(20);
                    out.writeInt(1000);
                    out.writeInt(1);
                    out.writeInt(7);
                    out.writeByte(1);
                    out.writeInt(2);
                    out.writeInt(4);
                }));
                break;
            }
            default:
                erro(c, f.tag, Protocol.NOT_ALLOWED, "admin only");
        }
    }

    static void erro(TaggedConnection c, int tag, byte code, String message) throws IOException {
        c.send(tag, Protocol.ERROR, Payload.write(out -> {
            out.writeByte(code);
            out.writeUTF(message);
        }));
    }

    public static void main(String[] args) throws Exception {
        ServerSocket ss = new ServerSocket(0);
        new Thread(() -> {
            try (TaggedConnection c = new TaggedConnection(ss.accept())) {
                while (true)
                    responde(c, c.receive());
            } catch (IOException e) {
                // o cliente fechou a ligacao
            }
        }).start();

        TaskService s = new TaskClient("localhost", ss.getLocalPort());

        s.register("ana", "segredo", "UMinho");
        verifica("registo", true);

        s.login("ana", "segredo");
        verifica("login certo", true);

        try {
            s.login("ana", "errada");
            verifica("login errado", false);
        } catch (ServiceException e) {
            verifica("login errado", e.code == Protocol.BAD_CREDENTIALS);
        }

        TaskGraph g = new TaskGraph();
        g.addNode("A");
        List<String> avisos = new ArrayList<>();
        List<String> output = s.submit(g, List.of("ola", "ção"), new TaskListener() {
            public void blocked() { avisos.add("blocked"); }
            public void resumed() { avisos.add("resumed"); }
        });
        verifica("resultado da tarefa", output.equals(List.of("ola", "ção")));
        verifica("avisos por ordem", avisos.equals(List.of("blocked", "resumed")));

        UserStatus u = s.status();
        verifica("estado", u.used == 5 && u.userLimit == 100
                && u.institutionUsed == 20 && u.institutionLimit == 1000
                && u.tasks.size() == 1 && u.tasks.get(0).submitTag == 7
                && u.tasks.get(0).blocked && u.tasks.get(0).stepsDone == 2
                && u.tasks.get(0).stepsTotal == 4);

        s.close();
        ss.close();
    }
}