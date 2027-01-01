package server;

import common.PayloadWriter;
import common.Protocol;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.Lock;
import java.util.concurrent.locks.ReentrantLock;

/** Utilizadores e instituicoes. Partilhado por todas as ligacoes. */
public class Accounts {
    private final Limits limits;
    private final Lock lock = new ReentrantLock();
    private final Map<String, User> users = new HashMap<>();
    private final Map<String, Institution> institutions = new HashMap<>();

    public Accounts(String adminName, String adminPassword, Limits limits) {
        this.limits = limits;
        users.put(adminName, new User(adminName, adminPassword, null, true));
    }

    public void register(String name, String password, String institutionName) throws RequestException {
        lock.lock();
        try {
            // verificar e inserir na mesma seccao critica
            if (users.containsKey(name))
                throw new RequestException(Protocol.USER_EXISTS, "user already exists");
            Institution institution = institutions.get(institutionName);
            if (institution == null) {
                institution = new Institution(institutionName, limits);
                institutions.put(institutionName, institution);
            }
            User user = new User(name, password, institution, false);
            users.put(name, user);
            institution.addUser(user);
        } finally {
            lock.unlock();
        }
    }

    public User login(String name, String password) throws RequestException {
        User user = findUser(name);
        if (user == null || !user.password.equals(password))
            throw new RequestException(Protocol.BAD_CREDENTIALS, "wrong name or password");
        return user;
    }

    public void newUserWindow(String name) throws RequestException {
        User user = findUser(name);
        if (user == null || user.admin)
            throw new RequestException(Protocol.UNKNOWN_NAME, "unknown user");
        user.institution.newUserWindow(user);
    }

    public void newInstitutionWindow(String name) throws RequestException {
        Institution institution;
        lock.lock();
        try {
            institution = institutions.get(name);
        } finally {
            lock.unlock();
        }
        if (institution == null)
            throw new RequestException(Protocol.UNKNOWN_NAME, "unknown institution");
        institution.newWindow();
    }

    /** Escreve todas as instituicoes, no formato de SYSTEM_REPLY. */
    public void writeStatus(PayloadWriter out) throws IOException {
        List<Institution> list;
        lock.lock();
        try {
            list = new ArrayList<>(institutions.values());
        } finally {
            lock.unlock();
        }
        // fora do lock: cada instituicao tem o seu
        out.writeInt(list.size());
        for (Institution institution : list)
            institution.writeStatus(out);
    }

    private User findUser(String name) {
        lock.lock();
        try {
            return users.get(name);
        } finally {
            lock.unlock();
        }
    }
}