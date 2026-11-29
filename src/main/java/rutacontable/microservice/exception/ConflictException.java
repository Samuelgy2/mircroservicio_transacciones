package rutacontable.microservice.exception;

/**
 * Conflicto con el estado actual de los datos, p. ej. referencia duplicada (HTTP 409).
 */
public class ConflictException extends RuntimeException {
    public ConflictException(String message) {
        super(message);
    }
}
