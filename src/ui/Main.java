package ui;

import client.AgentStatus;
import client.ServiceException;
import client.SystemStatus;
import client.TaskClient;
import client.TaskListener;
import client.TaskService;
import client.UserStatus;
import common.TaskGraph;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/** Interface de texto. So fala com o servidor atraves de TaskService. */
public class Main {
    private static final String HELP = """
            Comandos:
              registar <nome> <palavra-passe> <instituicao>
              login <nome> <palavra-passe>
              submeter <grafo> | <input> ...     ex.: submeter A B:0 C:0 A:1,2 | ola mundo
              estado                             tarefas em curso e consumo
            So para o administrador:
              agente <tipo> <host> <porto> <N>   regista um agente
              remover <host> <porto>             remove um agente
              relay <host> <porto>               usa o relay dessa maquina nos proximos agentes
              janela cliente <nome>              nova janela de um cliente
              janela instituicao <nome>          nova janela de uma instituicao
              sistema                            agentes, filas e consumo
            Outros:
              ajuda, sair""";

    private final TaskService service;

    private Main(TaskService service) {
        this.service = service;
    }

    /** Argumentos: [host [porto]] */
    public static void main(String[] args) throws IOException {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 12345;
        try (TaskService service = new TaskClient(host, port)) {
            System.out.println("Ligado a " + host + ":" + port + ". Escreve \"ajuda\" para ver os comandos.");
            new Main(service).run();
        }
    }

    private void run() throws IOException {
        BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
        String line = in.readLine();
        while (line != null && !line.trim().equals("sair")) {
            String command = line.trim();
            if (!command.isEmpty())
                attempt("", () -> execute(command));
            line = in.readLine();
        }
    }

    private interface Action {
        void run() throws IOException, ServiceException, InterruptedException;
    }

    /** Executa um pedido e mostra o erro, se houver. */
    private static void attempt(String prefix, Action action) {
        try {
            action.run();
        } catch (ServiceException e) {
            System.out.println(prefix + "Erro " + e.code + ": " + e.getMessage());
        } catch (IllegalArgumentException e) {
            System.out.println(prefix + "Comando invalido: " + e.getMessage());
        } catch (IOException e) {
            System.out.println(prefix + "Ligacao perdida: " + e.getMessage());
        } catch (InterruptedException e) {
            System.out.println(prefix + "Interrompido");
        }
    }

    private void execute(String line) throws IOException, ServiceException, InterruptedException {
        String[] w = line.split("\\s+");
        switch (w[0]) {
            case "ajuda":
                System.out.println(HELP);
                break;
            case "registar":
                check(w.length >= 4, "registar <nome> <palavra-passe> <instituicao>");
                service.register(w[1], w[2], rest(w, 3));
                System.out.println("Registado. Falta fazer login.");
                break;
            case "login":
                check(w.length == 3, "login <nome> <palavra-passe>");
                service.login(w[1], w[2]);
                System.out.println("Login feito como " + w[1] + ".");
                break;
            case "submeter":
                submit(line.substring("submeter".length()));
                break;
            case "estado":
                showStatus();
                break;
            case "agente":
                check(w.length == 5, "agente <tipo> <host> <porto> <N>");
                service.addAgent(w[1], w[2], number(w[3]), number(w[4]));
                System.out.println("Agente registado.");
                break;
            case "remover":
                check(w.length == 3, "remover <host> <porto>");
                remove(w[1], number(w[2]));
                break;
            case "relay":
                check(w.length == 3, "relay <host> <porto>");
                service.addRelay(w[1], number(w[2]));
                System.out.println("Relay registado.");
                break;
            case "janela":
                check(w.length >= 3, "janela cliente|instituicao <nome>");
                if (w[1].equals("cliente"))
                    service.newUserWindow(rest(w, 2));
                else if (w[1].equals("instituicao"))
                    service.newInstitutionWindow(rest(w, 2));
                else
                    check(false, "janela cliente|instituicao <nome>");
                System.out.println("Nova janela iniciada.");
                break;
            case "sistema":
                showSystem();
                break;
            default:
                System.out.println("Comando desconhecido. Escreve \"ajuda\".");
        }
    }

    /** Submete noutra thread, para se poder continuar a escrever comandos. */
    private void submit(String text) {
        int bar = text.indexOf('|');
        check(bar >= 0, "submeter <grafo> | <input> ...");
        TaskGraph graph = GraphParser.parse(text.substring(0, bar));
        List<String> input = new ArrayList<>();
        for (String s : text.substring(bar + 1).trim().split("\\s+"))
            if (!s.isEmpty())
                input.add(s);

        new Submission(graph, input).start();
    }

    /** Uma tarefa submetida. Os avisos chegam nesta mesma thread. */
    private class Submission extends Thread implements TaskListener {
        private final TaskGraph graph;
        private final List<String> input;
        private String prefix = "";

        Submission(TaskGraph graph, List<String> input) {
            this.graph = graph;
            this.input = input;
        }

        @Override
        public void run() {
            try {
                List<String> output = service.submit(graph, input, this);
                System.out.println(prefix + "resultado: " + output);
            } catch (ServiceException | IOException | InterruptedException e) {
                // so aqui se sabe o prefixo
                attempt(prefix, () -> {
                    throw e;
                });
            }
        }

        // o mesmo numero que aparece no comando "estado"
        @Override
        public void submitted(int submitTag) {
            prefix = "[tarefa " + submitTag + "] ";
            System.out.println(prefix + "submetida, com " + graph.size() + " etapas");
        }

        @Override
        public void blocked() {
            System.out.println(prefix + "bloqueada por falta de tokens");
        }

        @Override
        public void resumed() {
            System.out.println(prefix + "retomada");
        }
    }

    /** Tambem noutra thread: so acaba quando terminarem os RPCs em curso. */
    private void remove(String host, int port) {
        String prefix = "[" + host + ":" + port + "] ";
        System.out.println(prefix + "a remover...");
        new Thread(() -> attempt(prefix, () -> {
            service.removeAgent(host, port);
            System.out.println(prefix + "agente removido");
        })).start();
    }

    private void showStatus() throws IOException, ServiceException, InterruptedException {
        UserStatus s = service.status();
        System.out.println("Consumo do cliente: " + s.used + " de " + s.userLimit);
        System.out.println("Consumo da instituicao: " + s.institutionUsed + " de " + s.institutionLimit);
        System.out.println("Tarefas em curso: " + s.tasks.size());
        for (UserStatus.Task t : s.tasks)
            System.out.println("  tarefa " + t.submitTag + ": " + t.stepsDone + " de " + t.stepsTotal
                    + " etapas" + (t.blocked ? ", bloqueada" : ""));
    }

    private void showSystem() throws IOException, ServiceException, InterruptedException {
        SystemStatus s = service.systemStatus();
        System.out.println("Agentes registados: " + s.agents.size());
        for (AgentStatus a : s.agents)
            System.out.println("  " + a.type + " em " + a.host + ":" + a.port + ", " + a.running + " de "
                    + a.capacity + " etapas em curso" + state(a));
        for (SystemStatus.Queue q : s.queues)
            if (q.waiting > 0)
                System.out.println("Etapas " + q.type + " a espera de agente: " + q.waiting);
        for (SystemStatus.Institution i : s.institutions) {
            System.out.println("Instituicao " + i.name + ": " + i.used + " de " + s.institutionLimit
                    + " tokens, " + i.blockedSteps + " etapas bloqueadas");
            for (SystemStatus.User u : i.users)
                System.out.println("  " + u.name + ": " + u.used + " de " + s.userLimit + " tokens, "
                        + u.tasks + " tarefas em curso");
        }
    }

    private static String state(AgentStatus a) {
        if (a.removing)
            return ", a ser removido";
        if (a.links == 0)
            return ", SEM LIGACAO";
        if (a.links < a.capacity)
            return ", so " + a.links + " de " + a.capacity + " ligacoes ativas";
        return ", ligado";
    }

    private static void check(boolean ok, String usage) {
        if (!ok)
            throw new IllegalArgumentException("uso: " + usage);
    }

    private static int number(String s) {
        try {
            return Integer.parseInt(s);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(s + " nao e um numero");
        }
    }

    // o ultimo argumento pode ter espacos
    private static String rest(String[] words, int from) {
        String s = words[from];
        for (int i = from + 1; i < words.length; i++)
            s += " " + words[i];
        return s;
    }
}