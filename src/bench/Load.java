package bench;

import client.TaskClient;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Varias threads a repetir a mesma operacao durante um tempo fixo. O primeiro
 * segundo nao conta, para dar tempo a JVM de aquecer.
 */
public class Load {
    public interface Operation {
        void run(TaskClient client) throws Exception;
    }

    private static final long WARMUP = 1_000_000_000L;

    private static class Worker extends Thread {
        final TaskClient client;
        final Operation operation;
        final long start;
        final long end;
        final List<Long> times = new ArrayList<>();
        int errors = 0;

        Worker(TaskClient client, Operation operation, long start, long end) {
            this.client = client;
            this.operation = operation;
            this.start = start;
            this.end = end;
        }

        @Override
        public void run() {
            long before = System.nanoTime();
            while (before < end) {
                try {
                    operation.run(client);
                } catch (Exception e) {
                    errors++;
                    if (errors > 10)
                        return;
                }
                long after = System.nanoTime();
                if (before >= start && after <= end)
                    times.add(after - before);
                before = after;
            }
        }
    }

    public final double perSecond;
    public final double mean;    // ms
    public final double p50;     // ms
    public final double p99;     // ms
    public final int errors;

    private Load(List<Long> times, double seconds, int errors) {
        Collections.sort(times);
        long sum = 0;
        for (long t : times)
            sum += t;
        this.perSecond = times.size() / seconds;
        this.mean = times.isEmpty() ? 0 : sum / 1e6 / times.size();
        this.p50 = percentile(times, 0.50);
        this.p99 = percentile(times, 0.99);
        this.errors = errors;
    }

    private static double percentile(List<Long> sorted, double p) {
        if (sorted.isEmpty())
            return 0;
        return sorted.get((int) (p * (sorted.size() - 1))) / 1e6;
    }

    /** Lanca threadsPerClient threads por cada cliente e espera pelo fim. */
    public static Load run(List<TaskClient> clients, int threadsPerClient, int seconds, Operation operation)
            throws InterruptedException {
        long start = System.nanoTime() + WARMUP;
        long end = start + seconds * 1_000_000_000L;
        List<Worker> workers = new ArrayList<>();
        for (TaskClient client : clients)
            for (int i = 0; i < threadsPerClient; i++)
                workers.add(new Worker(client, operation, start, end));
        for (Worker w : workers)
            w.start();
        List<Long> times = new ArrayList<>();
        int errors = 0;
        for (Worker w : workers) {
            w.join();   // depois do join ja se pode ler o que a thread escreveu
            times.addAll(w.times);
            errors += w.errors;
        }
        return new Load(times, seconds, errors);
    }
}