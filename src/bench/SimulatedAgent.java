package bench;

import common.Payload;
import common.Wire;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;

/**
 * Agente simulado: cada etapa demora um tempo fixo e devolve o que recebeu. A
 * resposta segue num unico write, para medir o servidor sem as esperas do TCP
 * que o agent.jar provoca.
 */
public class SimulatedAgent {
    /** Devolve o porto onde fica a escuta. */
    public static int start(int capacity, int stepMillis) throws IOException {
        ServerSocket ss = new ServerSocket(0);
        for (int i = 0; i < capacity; i++)
            new Thread(() -> serve(ss, stepMillis)).start();
        return ss.getLocalPort();
    }

    private static void serve(ServerSocket ss, int stepMillis) {
        while (true) {
            try (Socket socket = ss.accept()) {
                DataInputStream in = new DataInputStream(socket.getInputStream());
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                while (true) {
                    int count = in.readInt();
                    List<String> strings = new ArrayList<>();
                    for (int i = 0; i < count; i++)
                        strings.add(in.readUTF());
                    if (stepMillis > 0)
                        Thread.sleep(stepMillis);
                    out.write(Payload.write(o -> Wire.writeStrList(o, strings)));
                }
            } catch (IOException e) {
                // ligacao fechada: aceitar outra
            } catch (InterruptedException e) {
                return;
            }
        }
    }
}