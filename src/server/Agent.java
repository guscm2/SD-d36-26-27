package server;

import common.Protocol;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Um agente registado: uma ligacao e uma thread por cada etapa concorrente. */
public class Agent {
    private static final int MAX_ATTEMPTS = 3;
    private static final int RECONNECT_MS = 1000;

    public final String type;
    public final String host;
    public final int port;
    public final int capacity;
    public final Machine machine;   // null se nao usa relay

    private final StepQueue queue;

    boolean connected = false;   // protegido pelo lock de Agents
    boolean removing = false;    // protegido pelo lock da StepQueue

    private final Lock lock = new ReentrantLock();
    private int running = 0;     // RPCs em curso
    private int threads;         // threads que ainda nao acabaram
    private Runnable onRemoved;

    public Agent(String type, String host, int port, int capacity, Machine machine, StepQueue queue) {
        this.type = type;
        this.host = host;
        this.port = port;
        this.capacity = capacity;
        this.machine = machine;
        this.queue = queue;
        this.threads = capacity;
    }

    /** Abre todas as ligacoes e so depois lanca as threads. */
    public void start() throws IOException {
        List<AgentLink> links = new ArrayList<>();
        try {
            for (int i = 0; i < capacity; i++) {
                AgentLink link = machine == null
                        ? new DirectLink(type, host, port)
                        : new RelayLink(type, port, machine);
                link.connect();
                links.add(link);
            }
        } catch (IOException e) {
            for (AgentLink link : links)
                link.close();
            throw e;
        }
        queue.agentAdded(this);
        for (AgentLink link : links)
            new Thread(() -> work(link)).start();
    }

    /** Nao espera: onRemoved e chamado quando acabar o ultimo RPC em curso. */
    public void remove(Runnable onRemoved) {
        lock.lock();
        try {
            this.onRemoved = onRemoved;
        } finally {
            lock.unlock();
        }
        for (Step step : queue.remove(this))
            step.task.undeliverable(step);
    }

    public boolean isRemoving() {
        return queue.isRemoving(this);
    }

    public int running() {
        lock.lock();
        try {
            return running;
        } finally {
            lock.unlock();
        }
    }

    private void work(AgentLink link) {
        boolean up = true;
        try {
            Step step = queue.take(this);
            while (step != null) {
                if (!step.task.isCancelled(step) && !execute(step, link)) {
                    // agente em baixo: tentar ate ele voltar, ou ser removido
                    up = false;
                    threadDown();
                    while (!isRemoving() && !reconnect(link))
                        Thread.sleep(RECONNECT_MS);
                    queue.threadUp(this);
                    up = true;
                }
                step = queue.take(this);
            }
        } catch (InterruptedException e) {
            // terminar
        } finally {
            link.close();
            if (up)
                threadDown();
            threadDone();
        }
    }

    private void threadDown() {
        for (Step step : queue.threadDown(this))
            step.task.undeliverable(step);
    }

    /** A ultima thread a sair completa a remocao. */
    private void threadDone() {
        Runnable callback = null;
        lock.lock();
        try {
            threads--;
            if (threads == 0)
                callback = onRemoved;
        } finally {
            lock.unlock();
        }
        if (callback != null)
            callback.run();
    }

    /** Devolve false se tiver ficado sem ligacao ao agente. */
    private boolean execute(Step step, AgentLink link) {
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            Output output;
            addRunning(1);
            try {
                output = link.call(step);
            } catch (IOException e) {
                link.close();
                if (isRemoving() || !reconnect(link)) {
                    // agente a sair ou em baixo: a etapa fica para outro
                    if (step.machine != null || !queue.addFirst(step))
                        step.task.undeliverable(step);
                    return false;
                }
                continue;
            } catch (RequestException e) {
                step.task.fail(e.code, e.getMessage());
                return true;
            } catch (LostInputException e) {
                step.task.undeliverable(step);
                return true;
            } finally {
                addRunning(-1);
            }
            step.task.stepDone(step, output);
            return true;
        }
        step.task.fail(Protocol.AGENT_FAILURE, "agent failed " + MAX_ATTEMPTS + " times");
        return true;
    }

    private void addRunning(int delta) {
        lock.lock();
        try {
            running += delta;
        } finally {
            lock.unlock();
        }
    }

    private static boolean reconnect(AgentLink link) {
        try {
            link.connect();
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}