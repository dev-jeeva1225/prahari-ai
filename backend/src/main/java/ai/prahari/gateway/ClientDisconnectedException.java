package ai.prahari.gateway;

/** The caller closed the connection while a stream was being written. */
public class ClientDisconnectedException extends RuntimeException {

    public ClientDisconnectedException(Throwable cause) {
        super("Client disconnected", cause);
    }
}
