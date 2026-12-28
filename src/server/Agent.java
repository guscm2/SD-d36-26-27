package server;

import common.Protocol;
import java.io.IOException;
import java.util.concurrent.locks.Condition;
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
    private int links = 0;       // threads com ligacao ao agente
    private int threads;         // threads que ainda nao acabaram
    private Runnable onRemoved;

    // arranque: as threads esperam umas pelas outras, como numa barreira
    private final Condition started = lock.newCondition();
    private int connecting;          // threads que ainda estao a ligar-se
    private boolean failed = false;  // alguma nao conseguiu
    private boolean ready = false;   // ja se sabe se o agente ficou registado

    public Agent(String type, String host, int port, int capacity, Machine machine, StepQueue queue) {
        this.type = type;
        this.host = host;
        this.port = port;
        this.capacity = capacity;
        this.machine = machine;
        this.queue = queue;
        this.threads = capacity;
        this.connecting = capacity;
    }

    /**
     * Nao espera: cada thread abre a sua propria ligacao, e so ela escreve
     * nesse socket. A ultima a acabar chama onConnected ou onFailed.
     */
    public void start(Runnable onConnected, Runnable onFailed) {
        for (int i = 0; i < capacity; i++) {
            AgentLink link = machine == null
                    ? new DirectLink(type, host, port)
                    : new RelayLink(type, port, machine);
            new Thread(() -> {
                try {
                    if (connectAll(link, onConnected, onFailed))
                        work(link);
                    else
                        link.close();
                } catch (InterruptedException e) {
                    link.close();
                }
            }).start();
        }
    }

    /** Liga-se e espera pelas outras threads. Verdade se todas conseguiram. */
    private boolean connectAll(AgentLink link, Runnable onConnected, Runnable onFailed)
            throws InterruptedException {
        boolean ok = reconnect(link);   // fora do lock: pode demorar
        boolean last;
        boolean success;
        lock.lock();
        try {
            if (ok)
                links++;
            else
                failed = true;
            connecting--;
            last = connecting == 0;
            while (!last && !ready)
                started.await();
            success = !failed;
        } finally {
            lock.unlock();
        }
        if (!last)
            return success;

        // fora do lock: a fila e os callbacks tem os seus
        if (success) {
            queue.agentAdded(this);
            onConnected.run();
        } else {
            onFailed.run();
        }
        lock.lock();
        try {
            ready = true;
            started.signalAll();   // todas tem mesmo de acordar
        } finally {
            lock.unlock();
        }
        return success;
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

    /** Quantas ligacoes estao ativas. Zero: o agente esta em baixo. */
    public int links() {
        lock.lock();
        try {
            return links;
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
                    threadUp();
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

    private void threadUp() {
        addLinks(1);
        queue.threadUp(this);
    }

    private void threadDown() {
        addLinks(-1);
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

    private void addLinks(int delta) {
        lock.lock();
        try {
            links += delta;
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