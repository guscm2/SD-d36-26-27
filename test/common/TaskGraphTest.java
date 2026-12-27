package common;

import java.io.IOException;
import java.util.Arrays;

public class TaskGraphTest {
    static int falhas = 0;

    static void verifica(String nome, boolean ok) {
        System.out.println((ok ? "OK     " : "FALHOU ") + nome);
        if (!ok) falhas++;
    }

    static byte[] bytes(TaskGraph g) throws IOException {
        return Payload.write(out -> g.serialize(out));
    }

    static TaskGraph le(byte[] b) throws IOException {
        return TaskGraph.deserialize(Payload.read(b));
    }

    static void rejeita(String nome, TaskGraph g) {
        try {
            g.validate();
            verifica(nome, false);
        } catch (IllegalArgumentException e) {
            verifica(nome, true);
        }
    }

    public static void main(String[] args) throws IOException {
        // o grafo do enunciado: A -> B, A -> C, (B, C) -> A
        TaskGraph g = new TaskGraph();
        int a = g.addNode("A");
        int b = g.addNode("B", a);
        int c = g.addNode("C", a);
        g.addNode("A", b, c);
        g.validate();
        byte[] ida = bytes(g);
        verifica("tamanho esperado (48 bytes)", ida.length == 48);
        verifica("ida e volta", Arrays.equals(ida, bytes(le(ida))));

        TaskGraph acentos = new TaskGraph();
        acentos.addNode("ção");
        verifica("acentos", Arrays.equals(bytes(acentos), bytes(le(bytes(acentos)))));

        rejeita("grafo vazio", new TaskGraph());

        TaskGraph ciclo = new TaskGraph();
        ciclo.addNode("A");
        ciclo.addNode("B", 0, 2);
        ciclo.addNode("C", 1);
        ciclo.addNode("D", 2);
        rejeita("ciclo", ciclo);

        TaskGraph duasEntradas = new TaskGraph();
        duasEntradas.addNode("A");
        duasEntradas.addNode("B");
        duasEntradas.addNode("C", 0, 1);
        rejeita("duas entradas", duasEntradas);

        TaskGraph duasSaidas = new TaskGraph();
        duasSaidas.addNode("A");
        duasSaidas.addNode("B", 0);
        duasSaidas.addNode("C", 0);
        rejeita("duas saidas", duasSaidas);

        TaskGraph repetida = new TaskGraph();
        repetida.addNode("A");
        repetida.addNode("B", 0, 0);
        rejeita("dependencia repetida", repetida);

        try {
            le(Arrays.copyOf(ida, ida.length - 3));
            verifica("mensagem cortada", false);
        } catch (IOException e) {
            verifica("mensagem cortada", true);
        }

        System.out.println(falhas == 0 ? "Tudo certo" : falhas + " falha(s)");
    }
}