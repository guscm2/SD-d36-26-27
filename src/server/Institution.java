package server;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Consumo de uma instituicao e dos seus utilizadores na janela atual. Um so
 * lock protege os dois, para as duas contas mudarem sempre em conjunto.
 */
public class Institution {
    private final Limits limits;

    private final Lock lock = new ReentrantLock();
    private int used = 0;
    private final Deque<Step> blocked = new ArrayDeque<>();   // por ordem de chegada

    public Institution(Limits limits) {
        this.limits = limits;
    }

    /** Gasta os tokens da etapa. Se nao houver, guarda-a e devolve false. */
    public boolean charge(Step step) {
        lock.lock();
        try {
            // uma etapa repetida ja foi paga
            if (step.task.isPaid(step) || tryCharge(step))
                return true;
            // se a tarefa entretanto acabou, nao vale a pena guardar a etapa
            if (step.task.stepBlocked(step))
                blocked.addLast(step);
            return false;
        } finally {
            lock.unlock();
        }
    }

    public void newUserWindow(User user) {
        List<Step> released;
        lock.lock();
        try {
            user.used = 0;
            released = release();
        } finally {
            lock.unlock();
        }
        launch(released);
    }

    public void newWindow() {
        List<Step> released;
        lock.lock();
        try {
            used = 0;
            released = release();
        } finally {
            lock.unlock();
        }
        launch(released);
    }

    /** Esquece as etapas desta tarefa que ja nao vao ser executadas. */
    public void removeCancelled(Task task) {
        lock.lock();
        try {
            int count = blocked.size();
            for (int i = 0; i < count; i++) {
                Step step = blocked.removeFirst();
                if (step.task != task || !task.isCancelled(step))
                    blocked.addLast(step);   // uma volta completa mantem a ordem
            }
        } finally {
            lock.unlock();
        }
    }

    /** Consumo atual do utilizador e da instituicao, lidos no mesmo instante. */
    public int[] usage(User user) {
        lock.lock();
        try {
            return new int[]{user.used, used};
        } finally {
            lock.unlock();
        }
    }

    // chamar com o lock
    private boolean tryCharge(Step step) {
        User user = step.task.user;
        int cost = limits.stepCost;
        if (limits.userLimit - user.used < cost || limits.institutionLimit - used < cost)
            return false;
        user.used += cost;
        used += cost;
        step.task.setPaid(step);
        return true;
    }

    /** Tira da espera as etapas que ja cabem nos limites. Chamar com o lock. */
    private List<Step> release() {
        List<Step> released = new ArrayList<>();
        int count = blocked.size();
        for (int i = 0; i < count; i++) {
            Step step = blocked.removeFirst();
            if (step.task.isCancelled(step))
                continue;
            if (tryCharge(step)) {
                step.task.stepResumed(step);
                released.add(step);
            } else {
                blocked.addLast(step);   // uma volta completa mantem a ordem
            }
        }
        return released;
    }

    private static void launch(List<Step> steps) {
        for (Step step : steps)
            step.task.enqueue(step);
    }
}