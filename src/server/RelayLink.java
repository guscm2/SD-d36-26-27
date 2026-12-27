package server;

import common.Frame;
import common.Payload;
import common.PayloadReader;
import common.Protocol;
import common.RelayProtocol;
import common.TaggedConnection;
import common.Wire;

import java.io.IOException;
import java.net.Socket;
import java.util.List;

public class RelayLink implements AgentLink {
    private final String type;
    private final int port;
    private final Machine machine;
    private TaggedConnection conn;

    public RelayLink(String type, int port, Machine machine) {
        this.type = type;
        this.port = port;
        this.machine = machine;
    }

    @Override
    public void connect() throws IOException {
        conn = new TaggedConnection(new Socket(machine.host, machine.relayPort));
        try {
            conn.send(0, RelayProtocol.OPEN, Payload.write(out -> {
                out.writeUTF(type);
                out.writeInt(port);
            }));
            conn.receive();   // OK. Se o agente nao responder, o relay fecha
        } catch (IOException e) {
            close();
            throw e;
        }
    }

    @Override
    public Output call(Step step) throws IOException, RequestException, LostInputException {
        List<Integer> freed = machine.takeFreed();
        byte[] payload = Payload.write(out -> {
            out.writeInt(freed.size());
            for (int run : freed)
                out.writeInt(run);
            out.writeInt(step.run);
            out.writeInt(step.id);
            out.writeInt(step.localReaders);
            out.writeByte(step.wantData ? 1 : 0);
            out.writeInt(step.parts.size());
            for (Step.Part part : step.parts) {
                if (part.data != null) {
                    out.writeByte(RelayProtocol.INLINE);
                    Wire.writeStrList(out, part.data);
                } else {
                    out.writeByte(RelayProtocol.STORED);
                    out.writeInt(part.from);
                }
            }
        });
        Frame reply;
        try {
            if (payload.length > Frame.MAX_PAYLOAD)
                throw new RequestException(Protocol.AGENT_FAILURE, "step input too large");
            conn.send(0, RelayProtocol.CALL, payload);
            reply = conn.receive();
        } catch (IOException | RequestException e) {
            for (int run : freed)
                machine.free(run);   // fica para o proximo pedido
            throw e;
        }

        if (reply.type == RelayProtocol.MISSING)
            throw new LostInputException();
        if (reply.type == RelayProtocol.TOO_LONG)
            throw new RequestException(Protocol.AGENT_FAILURE, "string too long for the agent");
        if (reply.type == RelayProtocol.TOO_LARGE)
            throw new RequestException(Protocol.AGENT_FAILURE, "step output too large");
        PayloadReader in = Payload.read(reply.payload);
        int size = in.readInt();
        boolean hasData = in.readByte() == 1;
        return new Output(hasData ? Wire.readStrList(in) : null, size);
    }

    @Override
    public void close() {
        try {
            if (conn != null)
                conn.close();
        } catch (IOException e) {
            // ja estava fechada
        }
    }
}