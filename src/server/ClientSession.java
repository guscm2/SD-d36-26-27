package server;

import common.Frame;
import common.Payload;
import common.PayloadReader;
import common.Protocol;
import common.TaggedConnection;
import common.TaskGraph;
import common.Wire;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Um cliente ligado: uma thread le os pedidos, outra escreve as respostas. */
public class ClientSession {
    // um cliente que deixe acumular mais do que isto e desligado
    private static final int MAX_QUEUED_FRAMES = 10_000;
    private static final long MAX_QUEUED_BYTES = 4L * Frame.MAX_PAYLOAD;
    // tarefas por acabar: acima disto, as novas sao recusadas
    private static final int MAX_PENDING_TASKS = 10_000;
    private static final long MAX_PENDING_BYTES = 4L * Frame.MAX_PAYLOAD;

    private final TaggedConnection conn;
    private final Accounts accounts;
    private final Agents agents;
    private final Limits limits;

    private final Lock lock = new ReentrantLock();
    private final Condition wakeWriter = lock.newCondition();
    private final Queue<Frame> queue = new ArrayDeque<>();
    private long queuedBytes = 0;
    private final Map<Integer, Task> tasks = new HashMap<>();   // em curso, por tag
    private long pendingBytes = 0;   // tamanho dos pedidos dessas tarefas
    private boolean closed = false;

    // so e usado pela thread que le
    private User user = null;

    public ClientSession(TaggedConnection conn, Accounts accounts, Agents agents, Limits limits) {
        this.conn = conn;
        this.accounts = accounts;
        this.agents = agents;
        this.limits = limits;
    }

    public void start() {
        new Thread(this::readLoop).start();
        new Thread(this::writeLoop).start();
    }

    /** Deixa a resposta na fila. Nunca bloqueia, mesmo que o cliente seja lento. */
    public void send(int tag, byte type, byte[] payload) {
        boolean tooSlow = false;
        lock.lock();
        try {
            if (closed)
                return;
            queue.add(new Frame(tag, type, payload));
            queuedBytes += payload.length;
            tooSlow = queue.size() > MAX_QUEUED_FRAMES || queuedBytes > MAX_QUEUED_BYTES;
            wakeWriter.signal();
        } finally {
            lock.unlock();
        }
        if (tooSlow)
            close();
    }

    public void sendError(int tag, byte code, String message) {
        try {
            send(tag, Protocol.ERROR, Payload.write(out -> {
                out.writeByte(code);
                out.writeUTF(message);
            }));
        } catch (IOException e) {
            close();   // mensagem impossivel de escrever
        }
    }

    private void writeLoop() {
        try {
            while (true) {
                Frame frame;
                lock.lock();
                try {
                    while (queue.isEmpty() && !closed)
                        wakeWriter.await();
                    if (closed)
                        return;
                    frame = queue.remove();
                    queuedBytes -= frame.payload.length;
                } finally {
                    lock.unlock();
                }
                // fora do lock: esta escrita pode bloquear
                conn.send(frame);
            }
        } catch (IOException | InterruptedException e) {
            // ligacao perdida
        } finally {
            close();
        }
    }

    private void readLoop() {
        try {
            while (true) {
                Frame frame = conn.receive();
                try {
                    handle(frame);
                } catch (RequestException e) {
                    sendError(frame.tag, e.code, e.getMessage());
                }
            }
        } catch (IOException e) {
            // o cliente saiu, ou enviou uma mensagem mal formada
        } finally {
            close();
            cancelTasks();
        }
    }

    private void handle(Frame frame) throws IOException, RequestException {
        PayloadReader in = Payload.read(frame.payload);

        if (frame.type == Protocol.REGISTER) {
            String name = in.readUTF();
            String password = in.readUTF();
            String institution = in.readUTF();
            accounts.register(name, password, institution);
            send(frame.tag, Protocol.OK, Payload.EMPTY);
            return;
        }
        if (frame.type == Protocol.LOGIN) {
            String name = in.readUTF();
            String password = in.readUTF();
            user = accounts.login(name, password);
            send(frame.tag, Protocol.OK, Payload.EMPTY);
            return;
        }

        // daqui para baixo so com login feito
        if (user == null)
            throw new RequestException(Protocol.NOT_AUTHENTICATED, "not authenticated");

        switch (frame.type) {
            case Protocol.SUBMIT:
                submit(frame.tag, in, frame.payload.length);
                break;
            case Protocol.STATUS:
                sendStatus(frame.tag);
                break;
            case Protocol.ADD_AGENT:
                requireAdmin();
                String type = in.readUTF();
                String host = in.readUTF();
                int port = in.readInt();
                int capacity = in.readInt();
                // a resposta so segue quando todas as ligacoes estiverem abertas
                agents.add(type, host, port, capacity,
                        () -> send(frame.tag, Protocol.OK, Payload.EMPTY),
                        () -> sendError(frame.tag, Protocol.AGENT_FAILURE, "cannot connect to agent"));
                break;
            case Protocol.ADD_RELAY:
                requireAdmin();
                String relayHost = in.readUTF();
                int relayPort = in.readInt();
                agents.addRelay(relayHost, relayPort,
                        () -> send(frame.tag, Protocol.OK, Payload.EMPTY),
                        () -> sendError(frame.tag, Protocol.AGENT_FAILURE, "cannot connect to relay"));
                break;
            case Protocol.NEW_WINDOW:
                requireAdmin();
                byte scope = in.readByte();
                String name = in.readUTF();
                if (scope == Protocol.SCOPE_USER)
                    accounts.newUserWindow(name);
                else
                    accounts.newInstitutionWindow(name);
                send(frame.tag, Protocol.OK, Payload.EMPTY);
                break;
            case Protocol.REMOVE_AGENT:
                requireAdmin();
                String agentHost = in.readUTF();
                int agentPort = in.readInt();
                // o OK so segue quando acabarem os RPCs em curso
                agents.remove(agentHost, agentPort, () -> send(frame.tag, Protocol.OK, Payload.EMPTY));
                break;
            case Protocol.SYSTEM_STATUS:
                requireAdmin();
                sendSystemStatus(frame.tag);
                break;
            default:
                throw new IOException("unknown request type: " + frame.type);
        }
    }

    private void requireAdmin() throws RequestException {
        if (!user.admin)
            throw new RequestException(Protocol.NOT_ALLOWED, "admin only");
    }

    /** So poe a tarefa a andar: a resposta segue quando ela acabar. */
    private void submit(int tag, PayloadReader in, int size) throws IOException, RequestException {
        if (user.admin)
            throw new RequestException(Protocol.NOT_ALLOWED, "the administrator cannot submit tasks");
        TaskGraph graph;
        try {
            graph = TaskGraph.deserialize(in);
        } catch (IOException | IllegalArgumentException e) {
            throw new RequestException(Protocol.INVALID_GRAPH, "invalid graph: " + e.getMessage());
        }
        List<String> input = Wire.readStrList(in);
        // uma etapa destas nunca caberia em nenhuma janela
        if (limits.stepCost > limits.userLimit || limits.stepCost > limits.institutionLimit)
            throw new RequestException(Protocol.COST_EXCEEDS_LIMIT, "step cost exceeds a token limit");
        Task task = new Task(this, user, tag, graph, input, size);
        lock.lock();
        try {
            // um ERROR com esta tag parecia ser a resposta da primeira tarefa
            if (tasks.containsKey(tag))
                throw new IOException("tag already in use: " + tag);
            // as tarefas bloqueadas ocupam memoria ate haver tokens
            if (tasks.size() >= MAX_PENDING_TASKS || pendingBytes + size > MAX_PENDING_BYTES)
                throw new RequestException(Protocol.TOO_MANY_TASKS, "too many unfinished tasks");
            tasks.put(tag, task);
            pendingBytes += size;
        } finally {
            lock.unlock();
        }
        user.institution.taskStarted(user);
        try {
            task.start(agents);
        } catch (RequestException e) {
            taskFinished(tag, task);
            throw e;
        }
    }

    /** A tarefa deixa de aparecer no estado do cliente. */
    public void taskFinished(int tag, Task task) {
        lock.lock();
        try {
            if (tasks.get(tag) != task)
                return;
            tasks.remove(tag);
            pendingBytes -= task.size;
        } finally {
            lock.unlock();
        }
        // fora do lock: a instituicao tem o seu
        task.user.institution.taskFinished(task.user);
    }

    private void sendStatus(int tag) throws IOException, RequestException {
        if (user.admin)
            throw new RequestException(Protocol.NOT_ALLOWED, "the administrator has no tasks");
        List<Task> running;
        lock.lock();
        try {
            running = new ArrayList<>();
            for (Task task : tasks.values())
                if (task.user == user)
                    running.add(task);
        } finally {
            lock.unlock();
        }
        // fora do lock: cada tarefa tem o seu
        int[] usage = user.institution.usage(user);
        send(tag, Protocol.STATUS_REPLY, Payload.write(out -> {
            out.writeInt(usage[0]);
            out.writeInt(limits.userLimit);
            out.writeInt(usage[1]);
            out.writeInt(limits.institutionLimit);
            out.writeInt(running.size());
            for (Task task : running)
                task.writeStatus(out);
        }));
    }

    private void sendSystemStatus(int tag) throws IOException {
        List<Agent> list = agents.list();
        send(tag, Protocol.SYSTEM_REPLY, Payload.write(out -> {
            out.writeInt(list.size());
            for (Agent agent : list) {
                out.writeUTF(agent.type);
                out.writeUTF(agent.host);
                out.writeInt(agent.port);
                out.writeInt(agent.capacity);
                out.writeInt(agent.running());
                out.writeInt(agent.links());
                out.writeByte(agent.isRemoving() ? 1 : 0);
            }
            agents.writeQueues(out);
            out.writeInt(limits.userLimit);
            out.writeInt(limits.institutionLimit);
            accounts.writeStatus(out);
        }));
    }

    /** So a thread que le o faz, porque nao tem nenhum lock nesse momento. */
    private void cancelTasks() {
        List<Task> running;
        lock.lock();
        try {
            running = new ArrayList<>(tasks.values());
        } finally {
            lock.unlock();
        }
        for (Task task : running)
            task.cancel();
    }

    private void close() {
        lock.lock();
        try {
            if (closed)
                return;
            closed = true;
            queue.clear();
            wakeWriter.signal();
        } finally {
            lock.unlock();
        }
        try {
            conn.close();
        } catch (IOException e) {
            // ja estava fechada
        }
    }
}