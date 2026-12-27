package ui;

import common.TaskGraph;

/**
 * Le um grafo escrito numa linha. Cada palavra e uma etapa, numerada a partir
 * de 0, com as dependencias a seguir a ":". O grafo do enunciado escreve-se
 * "A B:0 C:0 A:1,2".
 */
public class GraphParser {
    public static TaskGraph parse(String text) {
        TaskGraph graph = new TaskGraph();
        String[] words = text.trim().split("\\s+");
        for (int id = 0; id < words.length; id++) {
            String word = words[id];
            int colon = word.lastIndexOf(':');
            if (colon < 0) {
                if (id > 0)
                    throw new IllegalArgumentException("a etapa " + id + " (" + word + ") nao tem dependencias");
                graph.addNode(word);
                continue;
            }
            String[] numbers = word.substring(colon + 1).split(",");
            int[] deps = new int[numbers.length];
            for (int i = 0; i < numbers.length; i++) {
                try {
                    deps[i] = Integer.parseInt(numbers[i]);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("dependencia invalida em " + word);
                }
            }
            graph.addNode(word.substring(0, colon), deps);
        }
        graph.validate();
        return graph;
    }
}