package client;

import common.Frame;
import common.TaggedConnection;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Entrega cada frame recebida a thread que espera por essa tag. */
public class Demultiplexer implements AutoCloseable {
    private final TaggedConnection conn;
    private final Lock lock = new ReentrantLock();
    private final Map<Integer, Entry> entries = new HashMap<>();
    private IOException error = null;

    private class Entry {
        final Condition cond = lock.newCondition();
        final Deque<Frame> queue = new ArrayDeque<>();
        int waiting = 0;
    }

    public Demultiplexer(TaggedConnection conn) {
        this.conn = conn;
    }

    /** Lanca a unica thread que le da ligacao. */
    public void start() {
        new Thread(() -> {
            try {
                while (true) {
                    Frame frame = conn.receive();
                    lock.lock();
                    try {
                        Entry e = get(frame.tag);
                        e.queue.add(frame);
                        e.cond.signal();
                    } finally {
                        lock.unlock();
                    }
                }
            } catch (IOException ex) {
                // ligacao terminada: acordar toda a gente
                lock.lock();
                try {
                    error = ex;
                    for (Entry e : entries.values())
                        e.cond.signalAll();
                } finally {
                    lock.unlock();
                }
            }
        }).start();
    }

    public void send(int tag, byte type, byte[] payload) throws IOException {
        conn.send(tag, type, payload);
    }

    /** Bloqueia ate chegar uma frame com esta tag. */
    public Frame receive(int tag) throws IOException, InterruptedException {
        lock.lock();
        try {
            Entry e = get(tag);
            e.waiting++;
            try {
                while (e.queue.isEmpty() && error == null)
                    e.cond.await();
                if (e.queue.isEmpty())
                    throw new IOException("connection closed", error);
                return e.queue.remove();
            } finally {
                e.waiting--;
                // para o mapa nao crescer para sempre
                if (e.queue.isEmpty() && e.waiting == 0)
                    entries.remove(tag);
            }
        } finally {
            lock.unlock();
        }
    }

    // chamar sempre com o lock
    private Entry get(int tag) {
        Entry e = entries.get(tag);
        if (e == null) {
            e = new Entry();
            entries.put(tag, e);
        }
        return e;
    }

    @Override
    public void close() throws IOException {
        conn.close();
    }
}