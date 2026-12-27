package client;

/** O servidor respondeu ERROR. Os codigos estao em common.Protocol. */
public class ServiceException extends Exception {
    public final byte code;

    public ServiceException(byte code, String message) {
        super(message);
        this.code = code;
    }
}