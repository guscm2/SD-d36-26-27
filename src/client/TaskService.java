package client;

import common.TaskGraph;
import java.io.IOException;
import java.util.List;

/**
 * Biblioteca do cliente. Todas as operacoes bloqueiam ate chegar a resposta e
 * podem ser chamadas por varias threads ao mesmo tempo, sobre uma so ligacao.
 */
public interface TaskService extends AutoCloseable {
    void register(String name, String password, String institution)
            throws IOException, ServiceException, InterruptedException;

    void login(String name, String password)
            throws IOException, ServiceException, InterruptedException;

    /** Devolve o output da tarefa. O listener pode ser null. */
    List<String> submit(TaskGraph graph, List<String> input, TaskListener listener)
            throws IOException, ServiceException, InterruptedException;

    UserStatus status()
            throws IOException, ServiceException, InterruptedException;

    // so para o administrador

    void addAgent(String type, String host, int port, int capacity)
            throws IOException, ServiceException, InterruptedException;

    /** Os agentes registados depois nesta maquina passam a usar o relay. */
    void addRelay(String host, int port)
            throws IOException, ServiceException, InterruptedException;

    /** So retorna depois de terminarem os RPCs em curso nesse agente. */
    void removeAgent(String host, int port)
            throws IOException, ServiceException, InterruptedException;

    void newUserWindow(String user)
            throws IOException, ServiceException, InterruptedException;

    void newInstitutionWindow(String institution)
            throws IOException, ServiceException, InterruptedException;

    List<AgentStatus> systemStatus()
            throws IOException, ServiceException, InterruptedException;

    @Override
    void close() throws IOException;
}