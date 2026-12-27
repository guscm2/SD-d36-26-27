package server;

import common.AgentConnection;
import common.Protocol;
import common.Wire;

import java.io.IOException;
import java.util.List;

public class DirectLink implements AgentLink {
    private final String type;
    private final String host;
    private final int port;
    private AgentConnection conn;

    public DirectLink(String type, String host, int port) {
        this.type = type;
        this.host = host;
        this.port = port;
    }

    @Override
    public void connect() throws IOException {
        conn = new AgentConnection(host, port);
    }

    @Override
    public Output call(Step step) throws IOException, RequestException {
        List<String> input = step.input();
        if (!AgentConnection.fits(input, type))
            throw new RequestException(Protocol.AGENT_FAILURE, "string too long for the agent");
        List<String> output = conn.call(input);
        return new Output(output, Wire.size(output));
    }

    @Override
    public void close() {
        if (conn != null)
            conn.close();
    }
}