package client;

/**
 * Avisos sobre uma tarefa submetida. Sao chamados pela propria thread que
 * esta a espera no submit.
 */
public interface TaskListener {
    /** O numero com que a tarefa aparece em UserStatus. */
    default void submitted(int submitTag) {
    }

    void blocked();
    void resumed();
}