package relay;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Outputs guardados nesta maquina, por execucao de tarefa e por etapa. */
public class Store {
    private static class Entry {
        final List<String> data;
        int readers;   // etapas que ainda o vao usar

        Entry(List<String> data, int readers) {
            this.data = data;
            this.readers = readers;
        }
    }

    private final Lock lock = new ReentrantLock();
    private final Map<Integer, Map<Integer, Entry>> runs = new HashMap<>();
    private int connections = 0;

    public void connectionOpened() {
        lock.lock();
        try {
            connections++;
        } finally {
            lock.unlock();
        }
    }

    /** Sem nenhuma ligacao, o servidor foi-se embora: ja nada faz falta. */
    public void connectionClosed() {
        lock.lock();
        try {
            connections--;
            if (connections == 0)
                runs.clear();
        } finally {
            lock.unlock();
        }
    }

    public void put(int run, int step, List<String> data, int readers) {
        lock.lock();
        try {
            Map<Integer, Entry> steps = runs.get(run);
            if (steps == null) {
                steps = new HashMap<>();
                runs.put(run, steps);
            }
            steps.put(step, new Entry(data, readers));
        } finally {
            lock.unlock();
        }
    }

    /** O output guardado, ou null se nao estiver ca. */
    public List<String> get(int run, int step) {
        lock.lock();
        try {
            Map<Integer, Entry> steps = runs.get(run);
            if (steps == null || steps.get(step) == null)
                return null;
            return steps.get(step).data;
        } finally {
            lock.unlock();
        }
    }

    /** Uma etapa ja usou este output. Depois da ultima, apaga-o. */
    public void used(int run, int step) {
        lock.lock();
        try {
            Map<Integer, Entry> steps = runs.get(run);
            if (steps == null || steps.get(step) == null)
                return;
            Entry entry = steps.get(step);
            entry.readers--;
            if (entry.readers == 0)
                steps.remove(step);
            if (steps.isEmpty())
                runs.remove(run);
        } finally {
            lock.unlock();
        }
    }

    public void free(int run) {
        lock.lock();
        try {
            runs.remove(run);
        } finally {
            lock.unlock();
        }
    }

    /** Quantas execucoes tem dados guardados. */
    public int size() {
        lock.lock();
        try {
            return runs.size();
        } finally {
            lock.unlock();
        }
    }
}
