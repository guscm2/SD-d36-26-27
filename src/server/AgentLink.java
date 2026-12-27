package server;

import java.io.IOException;

/** Caminho ate um agente: direto, ou atraves do relay da maquina dele. */
public interface AgentLink {
    void connect() throws IOException;

    Output call(Step step) throws IOException, RequestException, LostInputException;

    void close();
}