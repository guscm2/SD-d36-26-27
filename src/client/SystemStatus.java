package client;

import java.util.List;

/** Conteudo de SYSTEM_REPLY. */
public class SystemStatus {
    /** Etapas de um tipo, a espera de um agente livre. */
    public static class Queue {
        public final String type;
        public final int waiting;

        public Queue(String type, int waiting) {
            this.type = type;
            this.waiting = waiting;
        }
    }

    public static class User {
        public final String name;
        public final int used;
        public final int tasks;   // em curso

        public User(String name, int used, int tasks) {
            this.name = name;
            this.used = used;
            this.tasks = tasks;
        }
    }

    public static class Institution {
        public final String name;
        public final int used;
        public final int blockedSteps;   // a espera de tokens
        public final List<User> users;

        public Institution(String name, int used, int blockedSteps, List<User> users) {
            this.name = name;
            this.used = used;
            this.blockedSteps = blockedSteps;
            this.users = users;
        }
    }

    public final List<AgentStatus> agents;
    public final List<Queue> queues;
    public final int userLimit;
    public final int institutionLimit;
    public final List<Institution> institutions;

    public SystemStatus(List<AgentStatus> agents, List<Queue> queues, int userLimit,
                        int institutionLimit, List<Institution> institutions) {
        this.agents = agents;
        this.queues = queues;
        this.userLimit = userLimit;
        this.institutionLimit = institutionLimit;
        this.institutions = institutions;
    }
}
