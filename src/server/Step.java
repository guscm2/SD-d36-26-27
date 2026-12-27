package server;

import java.util.ArrayList;
import java.util.List;

/** Uma etapa pronta a executar: ja tem os inputs todos. */
public class Step {
    /** Um input: os dados, ou a etapa cujo output esta guardado no relay. */
    public static class Part {
        public final List<String> data;   // null se esta no relay
        public final int from;

        public Part(List<String> data, int from) {
            this.data = data;
            this.from = from;
        }
    }

    public final Task task;
    public final int run;            // execucao da tarefa a que pertence
    public final int id;
    public final String type;
    public final Machine machine;    // onde tem de correr, ou null se for igual
    public final List<Part> parts;
    public final int localReaders;   // etapas que vao ler o output no relay
    public final boolean wantData;   // o servidor precisa dos dados

    long order;   // ordem de chegada: protegido pelo lock da StepQueue

    public Step(Task task, int run, int id, String type, Machine machine, List<Part> parts,
                int localReaders, boolean wantData) {
        this.task = task;
        this.run = run;
        this.id = id;
        this.type = type;
        this.machine = machine;
        this.parts = parts;
        this.localReaders = localReaders;
        this.wantData = wantData;
    }

    /** Os inputs todos juntos. So para etapas sem nada no relay. */
    public List<String> input() {
        List<String> input = new ArrayList<>();
        for (Part part : parts)
            input.addAll(part.data);
        return input;
    }
}