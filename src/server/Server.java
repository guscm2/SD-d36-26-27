package server;

import common.TaggedConnection;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;

/** Servidor de coordenacao. */
public class Server {
    private static final int DEFAULT_PORT = 12345;
    private static final String ADMIN_NAME = "admin";
    private static final String ADMIN_PASSWORD = "admin";
    private static final Limits DEFAULT_LIMITS = new Limits(1, 100, 1000);

    private final ServerSocket serverSocket;
    private final Limits limits;
    private final Accounts accounts;
    private final Agents agents = new Agents();

    public Server(int port, Limits limits) throws IOException {
        this.limits = limits;
        this.accounts = new Accounts(ADMIN_NAME, ADMIN_PASSWORD, limits);
        this.serverSocket = new ServerSocket(port);
    }

    public Server(int port) throws IOException {
        this(port, Limits.NONE);
    }

    public int port() {
        return serverSocket.getLocalPort();
    }

    /** Aceita clientes ate o servidor ser fechado. */
    public void run() throws IOException {
        while (true) {
            Socket socket = serverSocket.accept();
            new ClientSession(new TaggedConnection(socket), accounts, agents, limits).start();
        }
    }

    /** Argumentos: [porto [T LC LI]] */
    public static void main(String[] args) throws IOException {
        int port = args.length > 0 ? Integer.parseInt(args[0]) : DEFAULT_PORT;
        Limits limits = DEFAULT_LIMITS;
        if (args.length == 4)
            limits = new Limits(Integer.parseInt(args[1]), Integer.parseInt(args[2]), Integer.parseInt(args[3]));
        Server server = new Server(port, limits);
        System.out.println("Servidor a escuta no porto " + server.port() + " (T=" + limits.stepCost
                + ", LC=" + limits.userLimit + ", LI=" + limits.institutionLimit + ")");
        server.run();
    }
}