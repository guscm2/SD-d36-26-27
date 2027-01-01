package server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Etapas de um tipo, a espera de um agente desse tipo. As que tem dados no
 * relay de uma maquina so podem ser executadas por agentes dessa maquina.
 */
public class StepQueue {
    /** Os agentes de uma maquina. Os que nao usam relay ficam todos juntos. */
    private class Group {
        final Condition wakeAgent = lock.newCondition();
        final Deque<Step> pinned = new ArrayDeque<>();
        int threads = 0;   // threads com ligacao ao agente
    }

    private final Lock lock = new ReentrantLock();
    private final Map<Machine, Group> groups = new HashMap<>();   // null: sem relay
    private final Deque<Step> anywhere = new ArrayDeque<>();
    private int agents = 0;       // agentes registados que servem este tipo
    private long lastOrder = 0;

    // chamar com o lock
    private Group group(Machine machine) {
        Group group = groups.get(machine);
        if (group == null) {
            group = new Group();
            groups.put(machine, group);
        }
        return group;
    }

    public void agentAdded(Agent agent) {
        lock.lock();
        try {
            agents++;
            group(agent.machine).threads += agent.capacity;
        } finally {
            lock.unlock();
        }
    }

    public boolean hasAgents() {
        lock.lock();
        try {
            return agents > 0;
        } finally {
            lock.unlock();
        }
    }

    /** Etapas ja pagas, a espera de um agente livre. */
    public int waiting() {
        lock.lock();
        try {
            int count = anywhere.size();
            for (Group group : groups.values())
                count += group.pinned.size();
            return count;
        } finally {
            lock.unlock();
        }
    }

    /** As maquinas com relay onde este tipo de etapa pode correr. */
    public List<Machine> machines() {
        lock.lock();
        try {
            List<Machine> machines = new ArrayList<>();
            for (Map.Entry<Machine, Group> e : groups.entrySet())
                if (e.getKey() != null && e.getValue().threads > 0)
                    machines.add(e.getKey());
            return machines;
        } finally {
            lock.unlock();
        }
    }

    /** Devolve false se ja nao houver quem possa executar a etapa. */
    public boolean add(Step step) {
        lock.lock();
        try {
            if (agents == 0)
                return false;
            step.order = ++lastOrder;
            if (step.machine != null) {
                Group group = group(step.machine);
                if (group.threads == 0)
                    return false;
                group.pinned.addLast(step);
                group.wakeAgent.signal();
            } else {
                anywhere.addLast(step);
                signalOnePerGroup();
            }
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Uma etapa que nao chegou a ser executada e pode correr em qualquer lado. */
    public boolean addFirst(Step step) {
        lock.lock();
        try {
            if (agents == 0)
                return false;
            anywhere.addFirst(step);
            signalOnePerGroup();
            return true;
        } finally {
            lock.unlock();
        }
    }

    // sem relays ha um so grupo, e portanto um so signal
    private void signalOnePerGroup() {
        for (Group group : groups.values())
            group.wakeAgent.signal();
    }

    /** A proxima etapa, ou null se este agente estiver a ser removido. */
    public Step take(Agent agent) throws InterruptedException {
        lock.lock();
        try {
            Group group = group(agent.machine);
            while (group.pinned.isEmpty() && anywhere.isEmpty() && !agent.removing)
                group.wakeAgent.await();
            if (agent.removing)
                return null;
            // entre as duas filas, a que chegou primeiro
            if (anywhere.isEmpty())
                return group.pinned.removeFirst();
            if (group.pinned.isEmpty() || anywhere.peekFirst().order < group.pinned.peekFirst().order)
                return anywhere.removeFirst();
            return group.pinned.removeFirst();
        } finally {
            lock.unlock();
        }
    }

    /**
     * Uma thread ficou sem ligacao ao agente. Se era a ultima da maquina,
     * devolve as etapas que so ali podiam correr.
     */
    public List<Step> threadDown(Agent agent) {
        List<Step> orphans = new ArrayList<>();
        lock.lock();
        try {
            Group group = group(agent.machine);
            group.threads--;
            if (group.threads == 0) {
                orphans.addAll(group.pinned);
                group.pinned.clear();
            }
        } finally {
            lock.unlock();
        }
        return orphans;
    }

    public void threadUp(Agent agent) {
        lock.lock();
        try {
            group(agent.machine).threads++;
        } finally {
            lock.unlock();
        }
    }

    /**
     * O agente deixa de receber etapas. Se era o ultimo do tipo, devolve as
     * que estavam a espera, porque ja ninguem as pode executar.
     */
    public List<Step> remove(Agent agent) {
        List<Step> orphans = new ArrayList<>();
        lock.lock();
        try {
            agent.removing = true;
            agents--;
            if (agents == 0) {
                orphans.addAll(anywhere);
                anywhere.clear();
                for (Group group : groups.values()) {
                    orphans.addAll(group.pinned);
                    group.pinned.clear();
                }
            }
            // a condicao e partilhada com os outros agentes da maquina
            group(agent.machine).wakeAgent.signalAll();
        } finally {
            lock.unlock();
        }
        return orphans;
    }

    public boolean isRemoving(Agent agent) {
        lock.lock();
        try {
            return agent.removing;
        } finally {
            lock.unlock();
        }
    }
}