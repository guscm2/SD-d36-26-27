package server;

import common.Frame;
import common.Payload;
import common.PayloadWriter;
import common.Protocol;
import common.TaskGraph;
import common.Wire;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Uma tarefa submetida: sabe que etapas ja acabaram e quais podem arrancar. */
public class Task {
    private static final Lock runLock = new ReentrantLock();
    private static int lastRun = 0;

    public final User user;
    public final int size;                       // bytes do pedido
    private final ClientSession session;
    private final int tag;
    private final TaskGraph graph;
    private final List<String> input;

    // preenchidos no start() e depois so lidos
    private final List<StepQueue> queues = new ArrayList<>();
    private final List<List<Integer>> successors = new ArrayList<>();

    private final Lock lock = new ReentrantLock();
    private int run;                             // muda se for preciso recomecar
    private Machine[] machines;                  // onde corre cada etapa; null: em qualquer lado
    private final int[] missing;                 // dependencias que faltam a cada etapa
    private final int[] readers;                 // sucessores que ainda vao ler o output
    private final Output[] outputs;
    private final boolean[] paid;                // etapas que ja gastaram tokens
    private int stepsDone;
    private int blockedSteps = 0;                // etapas a espera de tokens
    private boolean finished = false;

    public Task(ClientSession session, User user, int tag, TaskGraph graph, List<String> input, int size) {
        this.user = user;
        this.size = size;
        this.session = session;
        this.tag = tag;
        this.graph = graph;
        this.input = input;
        this.machines = new Machine[graph.size()];
        this.missing = new int[graph.size()];
        this.readers = new int[graph.size()];
        this.outputs = new Output[graph.size()];
        this.paid = new boolean[graph.size()];
    }

    /** Lanca a etapa de entrada, ou recusa a tarefa se faltar algum agente. */
    public void start(Agents agents) throws RequestException {
        for (int id = 0; id < graph.size(); id++) {
            queues.add(agents.queue(graph.type(id)));
            successors.add(new ArrayList<>());
            for (int dep : graph.deps(id))
                successors.get(dep).add(id);
        }
        Step first;
        lock.lock();
        try {
            chooseMachines();
            first = newRun();
        } finally {
            lock.unlock();
        }
        launch(first);
    }

    // ---------------------------------------------------------- localidade

    /**
     * Escolhe a maquina de cada etapa, para as consecutivas ficarem juntas
     * sempre que possivel. Chamar com o lock.
     */
    private void chooseMachines() {
        List<List<Machine>> options = new ArrayList<>();
        for (StepQueue queue : queues)
            options.add(queue.machines());

        for (int id = 0; id < graph.size(); id++) {
            // de preferencia, onde ja esta algum dos inputs
            for (int dep : graph.deps(id))
                if (machines[id] == null && options.get(id).contains(machines[dep]))
                    machines[id] = machines[dep];
            // senao, uma maquina onde tambem possa correr a etapa seguinte
            if (machines[id] == null)
                machines[id] = sharedWithSuccessor(id, options);
        }
        // sem nenhuma vizinha na mesma maquina, tanto faz onde corre
        for (int id = 0; id < graph.size(); id++)
            if (machines[id] != null && localReaders(id) == 0 && !readsLocally(id))
                machines[id] = null;
    }

    private Machine sharedWithSuccessor(int id, List<List<Machine>> options) {
        List<Machine> shared = new ArrayList<>();
        for (Machine machine : options.get(id))
            for (int next : successors.get(id))
                if (options.get(next).contains(machine) && !shared.contains(machine))
                    shared.add(machine);
        if (shared.isEmpty())
            return null;
        // a tag vai variando, o que espalha as tarefas pelas maquinas
        return shared.get(Math.floorMod(tag, shared.size()));
    }

    private int localReaders(int id) {
        int count = 0;
        for (int next : successors.get(id))
            if (machines[id] != null && machines[next] == machines[id])
                count++;
        return count;
    }

    private boolean readsLocally(int id) {
        for (int dep : graph.deps(id))
            if (machines[dep] == machines[id])
                return true;
        return false;
    }

    /**
     * Ninguem pode executar esta etapa. Se era por ter dados numa maquina,
     * a tarefa recomeca sem localidade; os agentes nao tem estado, por isso
     * repetir etapas nao faz mal.
     */
    public void undeliverable(Step step) {
        if (step.machine == null) {
            fail(Protocol.NO_AGENT, "no agent for step type " + step.type);
            return;
        }
        Step first;
        boolean hadBlocked;
        lock.lock();
        try {
            if (finished || step.run != run)
                return;
            freeStored();
            machines = new Machine[graph.size()];
            hadBlocked = blockedSteps > 0;
            if (hadBlocked)
                session.send(tag, Protocol.RESUMED, Payload.EMPTY);
            blockedSteps = 0;
            first = newRun();
        } finally {
            lock.unlock();
        }
        if (hadBlocked)
            user.institution.removeCancelled(this);
        launch(first);
    }

    /** Os relays podem apagar os dados desta execucao. Chamar com o lock. */
    private void freeStored() {
        List<Machine> done = new ArrayList<>();
        for (Machine machine : machines)
            if (machine != null && !done.contains(machine)) {
                machine.free(run);
                done.add(machine);
            }
    }

    // ------------------------------------------------------------ execucao

    /** Poe tudo como no inicio e devolve a primeira etapa. Chamar com o lock. */
    private Step newRun() {
        runLock.lock();
        try {
            run = ++lastRun;
        } finally {
            runLock.unlock();
        }
        stepsDone = 0;
        for (int id = 0; id < graph.size(); id++) {
            missing[id] = graph.deps(id).length;
            readers[id] = successors.get(id).size();
            outputs[id] = null;
        }
        List<Step.Part> parts = new ArrayList<>();
        parts.add(new Step.Part(input, -1));
        return newStep(0, parts);
    }

    // chamar com o lock
    private Step newStep(int id, List<Step.Part> parts) {
        int local = localReaders(id);
        boolean last = id == graph.size() - 1;
        boolean wantData = last || local < successors.get(id).size();
        return new Step(this, run, id, graph.type(id), machines[id], parts, local, wantData);
    }

    /** Verdade se ja nao vale a pena executar esta etapa. */
    public boolean isCancelled(Step step) {
        lock.lock();
        try {
            return finished || step.run != run;
        } finally {
            lock.unlock();
        }
    }

    /** Chamado pela thread do agente que executou a etapa. */
    public void stepDone(Step step, Output output) {
        List<Step> ready = new ArrayList<>();
        boolean tooLarge = false;
        lock.lock();
        try {
            if (finished || step.run != run) {
                if (step.localReaders > 0)
                    step.machine.free(step.run);   // chegou tarde demais
                return;
            }
            stepsDone++;
            outputs[step.id] = output;
            for (int next : successors.get(step.id)) {
                missing[next]--;
                if (missing[next] == 0) {
                    tooLarge = tooLarge || inputSize(next) > Frame.MAX_PAYLOAD;
                    ready.add(newStep(next, collectInput(next)));
                }
            }
        } finally {
            lock.unlock();
        }

        if (step.id == graph.size() - 1)
            sendResult(output.data);
        else if (tooLarge)
            fail(Protocol.AGENT_FAILURE, "step input too large");
        else
            // fora do lock da tarefa: a instituicao e as filas tem os seus
            for (Step s : ready)
                launch(s);
    }

    // chamar com o lock
    private long inputSize(int id) {
        long size = 0;
        for (int dep : graph.deps(id))
            size += outputs[dep].size;
        return size;
    }

    /** Junta os outputs das dependencias. Chamar com o lock. */
    private List<Step.Part> collectInput(int id) {
        List<Step.Part> parts = new ArrayList<>();
        for (int dep : graph.deps(id)) {
            boolean stored = machines[id] != null && machines[dep] == machines[id];
            parts.add(new Step.Part(stored ? null : outputs[dep].data, dep));
        }
        for (int dep : graph.deps(id)) {
            readers[dep]--;
            if (readers[dep] == 0)
                outputs[dep] = null;   // ja ninguem precisa dele
        }
        return parts;
    }

    /** Uma etapa com os inputs prontos: falta ter tokens. */
    private void launch(Step step) {
        if (user.institution.charge(step))
            enqueue(step);
    }

    /** Uma etapa ja paga: falta ter um agente livre. */
    public void enqueue(Step step) {
        if (!queues.get(step.id).add(step))
            undeliverable(step);
    }

    // -------------------------------------------------------------- tokens

    public boolean isPaid(Step step) {
        lock.lock();
        try {
            return paid[step.id];
        } finally {
            lock.unlock();
        }
    }

    public void setPaid(Step step) {
        lock.lock();
        try {
            paid[step.id] = true;
        } finally {
            lock.unlock();
        }
    }

    /**
     * Uma etapa ficou sem tokens. O cliente so e avisado na primeira. Devolve
     * false se ja nao valer a pena executar a etapa.
     */
    public boolean stepBlocked(Step step) {
        lock.lock();
        try {
            if (finished || step.run != run)
                return false;
            blockedSteps++;
            if (blockedSteps == 1)
                session.send(tag, Protocol.BLOCKED, Payload.EMPTY);
            return true;
        } finally {
            lock.unlock();
        }
    }

    /** Uma etapa ja tem tokens. O cliente so e avisado na ultima. */
    public void stepResumed(Step step) {
        lock.lock();
        try {
            if (finished || step.run != run)
                return;
            blockedSteps--;
            if (blockedSteps == 0)
                session.send(tag, Protocol.RESUMED, Payload.EMPTY);
        } finally {
            lock.unlock();
        }
    }

    // ----------------------------------------------------- estado e fim

    /** Escreve o estado da tarefa, no formato de STATUS_REPLY. */
    public void writeStatus(PayloadWriter out) {
        lock.lock();
        try {
            out.writeInt(tag);
            out.writeByte(blockedSteps > 0 ? 1 : 0);
            out.writeInt(stepsDone);
            out.writeInt(graph.size());
        } finally {
            lock.unlock();
        }
    }

    private void sendResult(List<String> output) {
        try {
            byte[] payload = Payload.write(out -> Wire.writeStrList(out, output));
            if (payload.length > Frame.MAX_PAYLOAD)
                fail(Protocol.AGENT_FAILURE, "result too large");
            else if (finish())
                session.send(tag, Protocol.RESULT, payload);
        } catch (IOException e) {
            fail(Protocol.AGENT_FAILURE, "invalid result");
        }
    }

    public void fail(byte code, String message) {
        if (finish())
            session.sendError(tag, code, message);
    }

    /** O cliente saiu. */
    public void cancel() {
        finish();
    }

    /** So a primeira chamada devolve true: cada tarefa tem uma so resposta final. */
    private boolean finish() {
        boolean hadBlocked;
        lock.lock();
        try {
            if (finished)
                return false;
            finished = true;
            hadBlocked = blockedSteps > 0;
            freeStored();
        } finally {
            lock.unlock();
        }
        // fora do lock da tarefa: a instituicao tem o seu
        if (hadBlocked)
            user.institution.removeCancelled(this);
        session.taskFinished(tag, this);
        return true;
    }
}