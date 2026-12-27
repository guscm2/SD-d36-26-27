package server;

import common.Protocol;

import java.io.IOException;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Agentes registados e a fila de etapas de cada tipo. */
public class Agents {
    private final Lock lock = new ReentrantLock();
    private final Map<String, Agent> agents = new HashMap<>();       // por host:porto
    private final Map<String, StepQueue> queues = new HashMap<>();   // por tipo
    private final Map<String, Machine> machines = new HashMap<>();   // com relay, por host

    public void add(String type, String host, int port, int capacity) throws RequestException {
        if (port < 1 || port > 65535 || capacity < 1)
            throw new RequestException(Protocol.NOT_ALLOWED, "invalid port or capacity");

        String address = host + ":" + port;
        Agent agent;
        lock.lock();
        try {
            if (agents.containsKey(address))
                throw new RequestException(Protocol.NOT_ALLOWED, "agent already registered");
            StepQueue queue = queues.get(type);
            if (queue == null) {
                queue = new StepQueue();
                queues.put(type, queue);
            }
            agent = new Agent(type, host, port, capacity, machines.get(host), queue);
            agents.put(address, agent);   // reserva o endereco
        } finally {
            lock.unlock();
        }

        // ligar pode demorar, por isso e feito fora do lock
        boolean connected = false;
        try {
            agent.start();
            connected = true;
        } catch (IOException e) {
            throw new RequestException(Protocol.AGENT_FAILURE, "cannot connect to agent");
        } finally {
            lock.lock();
            try {
                if (connected)
                    agent.connected = true;
                else
                    agents.remove(address);
            } finally {
                lock.unlock();
            }
        }
    }

    /** Os agentes registados a partir de agora neste host usam o relay. */
    public void addRelay(String host, int port) throws RequestException {
        if (port < 1 || port > 65535)
            throw new RequestException(Protocol.NOT_ALLOWED, "invalid port");
        try {
            new Socket(host, port).close();   // so para confirmar que existe
        } catch (IOException e) {
            throw new RequestException(Protocol.AGENT_FAILURE, "cannot connect to relay");
        }
        lock.lock();
        try {
            machines.put(host, new Machine(host, port));
        } finally {
            lock.unlock();
        }
    }

    /** Nao espera: onRemoved e chamado quando a remocao estiver completa. */
    public void remove(String host, int port, Runnable onRemoved) throws RequestException {
        String address = host + ":" + port;
        Agent agent;
        lock.lock();
        try {
            agent = agents.get(address);
            if (agent == null || !agent.connected)
                throw new RequestException(Protocol.UNKNOWN_NAME, "unknown agent, or already being removed");
            agent.connected = false;   // um segundo pedido ja nao entra aqui
        } finally {
            lock.unlock();
        }
        agent.remove(() -> {
            lock.lock();
            try {
                agents.remove(address);
            } finally {
                lock.unlock();
            }
            onRemoved.run();
        });
    }

    public List<Agent> list() {
        lock.lock();
        try {
            return new ArrayList<>(agents.values());
        } finally {
            lock.unlock();
        }
    }

    /** A fila deste tipo de etapa, ou erro se nenhum agente o serve. */
    public StepQueue queue(String type) throws RequestException {
        StepQueue queue;
        lock.lock();
        try {
            queue = queues.get(type);
        } finally {
            lock.unlock();
        }
        if (queue == null || !queue.hasAgents())
            throw new RequestException(Protocol.NO_AGENT, "no agent for step type " + type);
        return queue;
    }
}