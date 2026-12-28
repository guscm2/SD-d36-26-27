package client;

/** Um agente em SYSTEM_REPLY. */
public class AgentStatus {
    public final String type;
    public final String host;
    public final int port;
    public final int capacity;
    public final int running;
    public final int links;   // ligacoes ativas; 0 se o agente estiver em baixo
    public final boolean removing;

    public AgentStatus(String type, String host, int port, int capacity, int running, int links,
                       boolean removing) {
        this.type = type;
        this.host = host;
        this.port = port;
        this.capacity = capacity;
        this.running = running;
        this.links = links;
        this.removing = removing;
    }
}