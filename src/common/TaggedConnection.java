package common;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.Socket;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Troca de frames sobre um socket. Pode ser usada por varias threads. */
public class TaggedConnection implements AutoCloseable {
    private final Socket socket;
    private final DataInputStream in;
    private final DataOutputStream out;
    private final Lock sendLock = new ReentrantLock();
    private final Lock receiveLock = new ReentrantLock();

    public TaggedConnection(Socket socket) throws IOException {
        this.socket = socket;
        this.in = new DataInputStream(socket.getInputStream());
        this.out = new DataOutputStream(socket.getOutputStream());
    }

    public void send(Frame frame) throws IOException {
        sendLock.lock();
        try {
            frame.serialize(out);
            out.flush();
        } finally {
            sendLock.unlock();
        }
    }

    public void send(int tag, byte type, byte[] payload) throws IOException {
        send(new Frame(tag, type, payload));
    }

    public Frame receive() throws IOException {
        receiveLock.lock();
        try {
            return Frame.deserialize(in);
        } finally {
            receiveLock.unlock();
        }
    }

    @Override
    public void close() throws IOException {
        socket.close();
    }
}