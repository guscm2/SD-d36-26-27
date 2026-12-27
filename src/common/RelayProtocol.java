package common;

/** Mensagens entre o servidor e o relay. Ver protocolo.md. */
public class RelayProtocol {
    // pedidos
    public static final byte OPEN = 1;
    public static final byte CALL = 2;

    // respostas
    public static final byte OK = 10;
    public static final byte OUTPUT = 11;
    public static final byte MISSING = 12;
    public static final byte TOO_LONG = 13;
    public static final byte TOO_LARGE = 14;

    // partes do input de uma etapa
    public static final byte INLINE = 0;
    public static final byte STORED = 1;
}