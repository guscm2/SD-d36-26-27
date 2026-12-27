package server;

import java.util.List;

/** O output de uma etapa: os dados, ou so o tamanho se ficaram no relay. */
public class Output {
    public final List<String> data;   // null se ficaram so no relay
    public final long size;

    public Output(List<String> data, long size) {
        this.data = data;
        this.size = size;
    }
}