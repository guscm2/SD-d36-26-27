package common;

/** Codigos definidos em protocolo.md. */
public class Protocol {
    // pedidos
    public static final byte REGISTER = 1;
    public static final byte LOGIN = 2;
    public static final byte SUBMIT = 3;
    public static final byte STATUS = 4;
    public static final byte ADD_AGENT = 5;
    public static final byte REMOVE_AGENT = 6;
    public static final byte NEW_WINDOW = 7;
    public static final byte SYSTEM_STATUS = 8;
    public static final byte ADD_RELAY = 9;

    // respostas
    public static final byte OK = 20;
    public static final byte ERROR = 21;
    public static final byte RESULT = 22;
    public static final byte BLOCKED = 23;
    public static final byte RESUMED = 24;
    public static final byte STATUS_REPLY = 25;
    public static final byte SYSTEM_REPLY = 26;

    // erros
    public static final byte NOT_AUTHENTICATED = 1;
    public static final byte BAD_CREDENTIALS = 2;
    public static final byte USER_EXISTS = 3;
    public static final byte NOT_ALLOWED = 4;
    public static final byte INVALID_GRAPH = 5;
    public static final byte NO_AGENT = 6;
    public static final byte COST_EXCEEDS_LIMIT = 7;
    public static final byte AGENT_FAILURE = 8;
    public static final byte UNKNOWN_NAME = 9;
    public static final byte TOO_MANY_TASKS = 10;

    // ambito do NEW_WINDOW
    public static final byte SCOPE_USER = 0;
    public static final byte SCOPE_INSTITUTION = 1;
}