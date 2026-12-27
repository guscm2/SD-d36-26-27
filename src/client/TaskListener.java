package client;

/**
 * Avisos sobre uma tarefa submetida. Sao chamados pela propria thread que
 * esta a espera no submit.
 */
public interface TaskListener {
    void blocked();
    void resumed();
}