package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/** Uma ligacao a um agente. Usada por uma so thread, um RPC de cada vez. */
public class AgentConnection {
    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;

    public AgentConnection(String host, int port) throws IOException {
        socket = new Socket(host, port);
        in = new DataInputStream(socket.getInputStream());
        out = new DataOutputStream(socket.getOutputStream());
    }

    public List<String> call(List<String> input) throws IOException {
        // num unico write, como nas frames
        out.write(Payload.write(o -> Wire.writeStrList(o, input)));
        out.flush();

        int count = in.readInt();
        List<String> output = new ArrayList<>();
        for (int i = 0; i < count; i++)
            output.add(in.readUTF());
        return output;
    }

    public void close() {
        try {
            socket.close();
        } catch (IOException e) {
            // ja estava fechada
        }
    }

    /**
     * O agente acrescenta "->tipo" a cada string e, se o resultado passar do
     * limite do writeUTF, nunca chega a responder.
     */
    public static boolean fits(List<String> input, String type) {
        int extra = Wire.utfLength("->" + type);
        for (String s : input)
            if (Wire.utfLength(s) + extra > 65535)
                return false;
        return true;
    }
}
