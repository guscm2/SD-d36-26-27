package server;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Uma maquina com relay. */
public class Machine {
    public final String host;
    public final int relayPort;

    private final Lock lock = new ReentrantLock();
    private List<Integer> toFree = new ArrayList<>();

    public Machine(String host, int relayPort) {
        this.host = host;
        this.relayPort = relayPort;
    }

    /** O relay pode apagar esta execucao. O aviso segue com o proximo pedido. */
    public void free(int run) {
        lock.lock();
        try {
            toFree.add(run);
        } finally {
            lock.unlock();
        }
    }

    public List<Integer> takeFreed() {
        lock.lock();
        try {
            List<Integer> freed = toFree;
            toFree = new ArrayList<>();
            return freed;
        } finally {
            lock.unlock();
        }
    }
}