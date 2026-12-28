package common;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public class TaskGraph {
    public static class Node {
        String type;
        int[] deps;
    }

    private final List<Node> nodes = new ArrayList<>();

    public int addNode(String type, int... deps){
        Node n = new Node();
        n.type = type;
        n.deps = deps.clone();
        nodes.add(n);
        return nodes.size()-1;
    }

    public int size() {
        return nodes.size();
    }

    public String type(int id) {
        return nodes.get(id).type;
    }

    public int[] deps(int id) {
        return nodes.get(id).deps.clone();
    }

    public void validate() {
        if (nodes.isEmpty()) throw new IllegalArgumentException("empty graph");
        int j = 0;
        boolean[] booleans = new boolean[nodes.size()];
        for (Node n : this.nodes) {
            if (j > 0 && n.deps.length == 0) throw new IllegalArgumentException("Node without dependencies");
            boolean[] seen = new boolean[nodes.size()];
            for (int i : n.deps) {
                if (i < 0 || i > nodes.size() - 1 || i >= j ) throw new IllegalArgumentException("Dependency cant exist");
                if (seen[i]) throw new IllegalArgumentException("Repeated Dependencies");
                seen[i] = true;
                booleans[i] = true;
            }
            j++;
        }
        for (int h = 0; h < nodes.size()-1; h++){
            if (booleans[h] != true) throw new IllegalArgumentException("Node without being dependant");
        }
    }

    private static final int MAX_NODES = 10_000;

    public void serialize(PayloadWriter out) throws IOException {
        out.writeInt(nodes.size());
        for (Node n : nodes) {
            out.writeUTF(n.type);
            out.writeInt(n.deps.length);
            for (int dep : n.deps)
                out.writeInt(dep);
        }
    }

    public static TaskGraph deserialize(PayloadReader in) throws IOException {
        TaskGraph graph = new TaskGraph();
        int count = readCount(in, MAX_NODES);
        for (int id = 0; id < count; id++) {
            String type = in.readUTF();
            int[] deps = new int[readCount(in, id)];   // node id has at most id deps
            for (int i = 0; i < deps.length; i++)
                deps[i] = in.readInt();
            graph.addNode(type, deps);
        }
        graph.validate();
        return graph;
    }

    private static int readCount(PayloadReader in, int max) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max)
            throw new IOException("invalid count: " + n);
        return n;
    }
}