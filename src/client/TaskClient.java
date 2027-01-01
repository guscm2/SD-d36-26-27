package client;

import common.Frame;
import common.Payload;
import common.PayloadReader;
import common.Protocol;
import common.TaggedConnection;
import common.TaskGraph;
import common.Wire;
import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Implementacao da biblioteca do cliente (o stub). */
public class TaskClient implements TaskService {
    private final Demultiplexer demux;
    private final Lock tagLock = new ReentrantLock();
    private int lastTag = 0;

    public TaskClient(String host, int port) throws IOException {
        demux = new Demultiplexer(new TaggedConnection(new Socket(host, port)));
        demux.start();
    }

    @Override
    public void register(String name, String password, String institution)
            throws IOException, ServiceException, InterruptedException {
        call(Protocol.REGISTER, Payload.write(out -> {
            out.writeUTF(name);
            out.writeUTF(password);
            out.writeUTF(institution);
        }), Protocol.OK);
    }

    @Override
    public void login(String name, String password)
            throws IOException, ServiceException, InterruptedException {
        call(Protocol.LOGIN, Payload.write(out -> {
            out.writeUTF(name);
            out.writeUTF(password);
        }), Protocol.OK);
    }

    @Override
    public List<String> submit(TaskGraph graph, List<String> input, TaskListener listener)
            throws IOException, ServiceException, InterruptedException {
        byte[] payload = Payload.write(out -> {
            graph.serialize(out);
            Wire.writeStrList(out, input);
        });
        int tag = newTag();
        if (listener != null)
            listener.submitted(tag);
        demux.send(tag, Protocol.SUBMIT, payload);

        // podem chegar varios avisos antes da resposta final
        Frame reply = demux.receive(tag);
        while (reply.type == Protocol.BLOCKED || reply.type == Protocol.RESUMED) {
            if (listener != null) {
                if (reply.type == Protocol.BLOCKED)
                    listener.blocked();
                else
                    listener.resumed();
            }
            reply = demux.receive(tag);
        }
        return Wire.readStrList(check(reply, Protocol.RESULT));
    }

    @Override
    public UserStatus status() throws IOException, ServiceException, InterruptedException {
        PayloadReader in = call(Protocol.STATUS, Payload.EMPTY, Protocol.STATUS_REPLY);
        int used = in.readInt();
        int userLimit = in.readInt();
        int institutionUsed = in.readInt();
        int institutionLimit = in.readInt();
        int count = in.readInt();
        List<UserStatus.Task> tasks = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            int submitTag = in.readInt();
            boolean blocked = in.readByte() == 1;
            int stepsDone = in.readInt();
            int stepsTotal = in.readInt();
            tasks.add(new UserStatus.Task(submitTag, blocked, stepsDone, stepsTotal));
        }
        return new UserStatus(used, userLimit, institutionUsed, institutionLimit, tasks);
    }

    @Override
    public void addAgent(String type, String host, int port, int capacity)
            throws IOException, ServiceException, InterruptedException {
        call(Protocol.ADD_AGENT, Payload.write(out -> {
            out.writeUTF(type);
            out.writeUTF(host);
            out.writeInt(port);
            out.writeInt(capacity);
        }), Protocol.OK);
    }

    @Override
    public void addRelay(String host, int port)
            throws IOException, ServiceException, InterruptedException {
        call(Protocol.ADD_RELAY, Payload.write(out -> {
            out.writeUTF(host);
            out.writeInt(port);
        }), Protocol.OK);
    }

    @Override
    public void removeAgent(String host, int port)
            throws IOException, ServiceException, InterruptedException {
        call(Protocol.REMOVE_AGENT, Payload.write(out -> {
            out.writeUTF(host);
            out.writeInt(port);
        }), Protocol.OK);
    }

    @Override
    public void newUserWindow(String user)
            throws IOException, ServiceException, InterruptedException {
        newWindow(Protocol.SCOPE_USER, user);
    }

    @Override
    public void newInstitutionWindow(String institution)
            throws IOException, ServiceException, InterruptedException {
        newWindow(Protocol.SCOPE_INSTITUTION, institution);
    }

    private void newWindow(byte scope, String name)
            throws IOException, ServiceException, InterruptedException {
        call(Protocol.NEW_WINDOW, Payload.write(out -> {
            out.writeByte(scope);
            out.writeUTF(name);
        }), Protocol.OK);
    }

    @Override
    public SystemStatus systemStatus()
            throws IOException, ServiceException, InterruptedException {
        PayloadReader in = call(Protocol.SYSTEM_STATUS, Payload.EMPTY, Protocol.SYSTEM_REPLY);
        int count = in.readInt();
        List<AgentStatus> agents = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String type = in.readUTF();
            String host = in.readUTF();
            int port = in.readInt();
            int capacity = in.readInt();
            int running = in.readInt();
            int links = in.readInt();
            boolean removing = in.readByte() == 1;
            agents.add(new AgentStatus(type, host, port, capacity, running, links, removing));
        }
        List<SystemStatus.Queue> queues = new ArrayList<>();
        int queueCount = in.readInt();
        for (int i = 0; i < queueCount; i++) {
            String type = in.readUTF();
            queues.add(new SystemStatus.Queue(type, in.readInt()));
        }
        int userLimit = in.readInt();
        int institutionLimit = in.readInt();
        List<SystemStatus.Institution> institutions = new ArrayList<>();
        int institutionCount = in.readInt();
        for (int i = 0; i < institutionCount; i++)
            institutions.add(readInstitution(in));
        return new SystemStatus(agents, queues, userLimit, institutionLimit, institutions);
    }

    private static SystemStatus.Institution readInstitution(PayloadReader in) throws IOException {
        String name = in.readUTF();
        int used = in.readInt();
        int blockedSteps = in.readInt();
        int count = in.readInt();
        List<SystemStatus.User> users = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String user = in.readUTF();
            int userUsed = in.readInt();
            int tasks = in.readInt();
            users.add(new SystemStatus.User(user, userUsed, tasks));
        }
        return new SystemStatus.Institution(name, used, blockedSteps, users);
    }

    @Override
    public void close() throws IOException {
        demux.close();
    }

    /** Envia um pedido e espera pela sua unica resposta. */
    private PayloadReader call(byte type, byte[] payload, byte expected)
            throws IOException, ServiceException, InterruptedException {
        int tag = newTag();
        demux.send(tag, type, payload);
        return check(demux.receive(tag), expected);
    }

    /** Devolve o conteudo da resposta, ou lanca o erro que ela traz. */
    private static PayloadReader check(Frame reply, byte expected)
            throws IOException, ServiceException {
        PayloadReader in = Payload.read(reply.payload);
        if (reply.type == Protocol.ERROR) {
            byte code = in.readByte();
            throw new ServiceException(code, in.readUTF());
        }
        if (reply.type != expected)
            throw new IOException("unexpected reply type: " + reply.type);
        return in;
    }

    private int newTag() {
        tagLock.lock();
        try {
            return ++lastTag;
        } finally {
            tagLock.unlock();
        }
    }
}