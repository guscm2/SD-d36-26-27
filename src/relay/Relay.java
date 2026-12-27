package relay;

import common.AgentConnection;
import common.Frame;
import common.Payload;
import common.PayloadReader;
import common.RelayProtocol;
import common.TaggedConnection;
import common.Wire;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

/**
 * Corre na mesma maquina que os agentes e fica entre eles e o servidor. Guarda
 * os outputs que so vao ser usados por outras etapas nesta maquina.
 */
public class Relay {
    private final ServerSocket serverSocket;
    private final Store store = new Store();

    public Relay(int port) throws IOException {
        serverSocket = new ServerSocket(port);
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    public int stored() {
        return store.size();
    }

    public void close() throws IOException {
        serverSocket.close();
    }

    public void run() throws IOException {
        while (true) {
            TaggedConnection conn = new TaggedConnection(serverSocket.accept());
            new Thread(() -> serve(conn)).start();
        }
    }

    /** Cada ligacao do servidor corresponde a uma ligacao a um agente. */
    private void serve(TaggedConnection conn) {
        store.connectionOpened();
        AgentConnection agent = null;
        try (conn) {
            PayloadReader open = Payload.read(conn.receive().payload);
            String type = open.readUTF();
            agent = new AgentConnection("localhost", open.readInt());
            conn.send(0, RelayProtocol.OK, Payload.EMPTY);
            while (true)
                conn.send(call(Payload.read(conn.receive().payload), type, agent));
        } catch (IOException e) {
            // o servidor ou o agente fechou: fecham-se as duas ligacoes
        } finally {
            if (agent != null)
                agent.close();
            store.connectionClosed();
        }
    }

    private Frame call(PayloadReader in, String type, AgentConnection agent) throws IOException {
        int freed = in.readInt();
        for (int i = 0; i < freed; i++)
            store.free(in.readInt());

        int run = in.readInt();
        int step = in.readInt();
        int readers = in.readInt();
        boolean wantData = in.readByte() == 1;

        List<String> input = new ArrayList<>();
        List<Integer> stored = new ArrayList<>();
        int parts = in.readInt();
        for (int i = 0; i < parts; i++) {
            if (in.readByte() == RelayProtocol.INLINE) {
                input.addAll(Wire.readStrList(in));
            } else {
                int from = in.readInt();
                List<String> data = store.get(run, from);
                if (data == null)
                    return new Frame(0, RelayProtocol.MISSING, Payload.EMPTY);
                input.addAll(data);
                stored.add(from);
            }
        }
        if (!AgentConnection.fits(input, type))
            return new Frame(0, RelayProtocol.TOO_LONG, Payload.EMPTY);

        List<String> output = agent.call(input);

        // so agora: se o agente falhar, a etapa repete-se com os mesmos inputs
        for (int from : stored)
            store.used(run, from);
        long size = Wire.size(output);
        if (size > Frame.MAX_PAYLOAD - 16)
            return new Frame(0, RelayProtocol.TOO_LARGE, Payload.EMPTY);
        if (readers > 0)
            store.put(run, step, output, readers);
        return new Frame(0, RelayProtocol.OUTPUT, Payload.write(out -> {
            out.writeInt((int) size);
            out.writeByte(wantData ? 1 : 0);
            if (wantData)
                Wire.writeStrList(out, output);
        }));
    }

    /** Argumento: porto */
    public static void main(String[] args) throws IOException {
        Relay relay = new Relay(Integer.parseInt(args[0]));
        System.out.println("Relay a escuta no porto " + relay.port());
        relay.run();
    }
}