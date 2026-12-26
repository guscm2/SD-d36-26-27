import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

public class TaskGraph {
    public static class Node {
        String type;
        int[] deps;
    }

    private final List<Node> nodes = new ArrayList<>();

    public int addNode(String type, int... deps){
        Node n = new Node();
        n.type = type;
        n.deps = deps;
        nodes.add(n);
        return nodes.size()-1;
    }

    public void validate() {
        if (nodes.isEmpty()) throw new IllegalArgumentException("empty graph");
        int j = 0;
        boolean[] booleans = new boolean[nodes.size()];
        for (Node n : this.nodes) {
            if (j > 0 && n.deps.length == 0) throw new IllegalArgumentException("Node without dependencies");
            if (Arrays.stream(n.deps).distinct().count() != n.deps.length) throw new IllegalArgumentException("Repeated Dependencies");
            for (int i : n.deps) {
                if (i < 0 || i > nodes.size() - 1 || i >= j ) throw new IllegalArgumentException("Dependency cant exist");
                booleans[i] = true;
            }
            j++;
        }
        for (int h = 0; h < nodes.size()-1; h++){
            if (booleans[h] != true) throw new IllegalArgumentException("Node without being dependant");
        }
    }

    private static final int MAX_NODES = 10_000;
    private static final int MAX_TYPE_BYTES = 1_000;

    public void serialize(DataOutputStream out) throws IOException {
        out.writeInt(nodes.size());
        for (Node n : nodes) {
            byte[] type = n.type.getBytes(StandardCharsets.UTF_8);
            out.writeInt(type.length);
            out.write(type);
            out.writeInt(n.deps.length);
            for (int dep : n.deps)
                out.writeInt(dep);
        }
    }
    
    public static TaskGraph deserialize(DataInputStream in) throws IOException {
        TaskGraph graph = new TaskGraph();
        int count = readCount(in, MAX_NODES);
        for (int id = 0; id < count; id++) {
            byte[] type = new byte[readCount(in, MAX_TYPE_BYTES)];
            in.readFully(type);
            int[] deps = new int[readCount(in, id)];   // node id has at most id deps
            for (int i = 0; i < deps.length; i++)
                deps[i] = in.readInt();
            graph.addNode(new String(type, StandardCharsets.UTF_8), deps);
        }
        graph.validate();
        return graph;
    }
    
    private static int readCount(DataInputStream in, int max) throws IOException {
        int n = in.readInt();
        if (n < 0 || n > max)
            throw new IOException("invalid count: " + n);
        return n;
    }
}