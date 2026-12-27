package server;

/** Pedido recusado: o cliente recebe ERROR com este codigo. */
public class RequestException extends Exception {
    public final byte code;

    public RequestException(byte code, String message) {
        super(message);
        this.code = code;
    }
}