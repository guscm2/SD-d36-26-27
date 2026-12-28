package bench;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Simula uma rede com largura de banda limitada entre o servidor e a maquina
 * dos agentes: tudo o que passa pelos tuneis partilha o mesmo limite.
 */
public class Network {
    private final double bytesPerNano;
    private final Lock lock = new ReentrantLock();
    private long busyUntil = System.nanoTime();

    public Network(double megabytesPerSecond) {
        bytesPerNano = megabytesPerSecond * 1e6 / 1e9;
    }

    /** Abre um tunel para este porto e devolve o porto por onde se entra. */
    public int tunnel(int port) throws IOException {
        ServerSocket ss = new ServerSocket(0);
        new Thread(() -> {
            try {
                while (true) {
                    Socket a = ss.accept();
                    Socket b = new Socket("localhost", port);
                    new Thread(() -> copy(a, b)).start();
                    new Thread(() -> copy(b, a)).start();
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }).start();
        return ss.getLocalPort();
    }

    private void copy(Socket from, Socket to) {
        byte[] buffer = new byte[65536];
        try (from; to) {
            DataInputStream in = new DataInputStream(from.getInputStream());
            DataOutputStream out = new DataOutputStream(to.getOutputStream());
            int n = in.read(buffer);
            while (n > 0) {
                transmit(n);
                out.write(buffer, 0, n);
                n = in.read(buffer);
            }
        } catch (IOException | InterruptedException e) {
            // ligacao fechada
        }
    }

    /** Espera o tempo que estes bytes demorariam a passar na rede. */
    private void transmit(int bytes) throws InterruptedException {
        long wait;
        lock.lock();
        try {
            long now = System.nanoTime();
            busyUntil = Math.max(now, busyUntil) + (long) (bytes / bytesPerNano);
            wait = busyUntil - now;
        } finally {
            lock.unlock();
        }
        if (wait > 1_000_000)
            Thread.sleep(wait / 1_000_000);
    }
}