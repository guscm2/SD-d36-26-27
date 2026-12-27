package client;

import java.util.List;

/** Conteudo de STATUS_REPLY. */
public class UserStatus {
    public static class Task {
        public final int submitTag;
        public final boolean blocked;
        public final int stepsDone;
        public final int stepsTotal;

        public Task(int submitTag, boolean blocked, int stepsDone, int stepsTotal) {
            this.submitTag = submitTag;
            this.blocked = blocked;
            this.stepsDone = stepsDone;
            this.stepsTotal = stepsTotal;
        }
    }

    public final int used;
    public final int userLimit;
    public final int institutionUsed;
    public final int institutionLimit;
    public final List<Task> tasks;

    public UserStatus(int used, int userLimit, int institutionUsed, int institutionLimit, List<Task> tasks) {
        this.used = used;
        this.userLimit = userLimit;
        this.institutionUsed = institutionUsed;
        this.institutionLimit = institutionLimit;
        this.tasks = tasks;
    }
}