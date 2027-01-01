package server;

/** Conta de um utilizador. */
public class User {
    public final String name;
    public final String password;
    public final Institution institution;   // null no administrador
    public final boolean admin;

    // consumo na janela atual: protegido pelo lock da instituicao
    int used = 0;
    // tarefas em curso, em todas as ligacoes: protegido pelo mesmo lock
    int tasks = 0;

    public User(String name, String password, Institution institution, boolean admin) {
        this.name = name;
        this.password = password;
        this.institution = institution;
        this.admin = admin;
    }
}