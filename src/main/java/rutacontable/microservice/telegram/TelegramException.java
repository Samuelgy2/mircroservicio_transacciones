package rutacontable.microservice.telegram;

/**
 * Fallo al llamar a la API de Telegram. El mensaje nunca incluye el token.
 */
public class TelegramException extends RuntimeException {

    public TelegramException(String message) {
        super(message);
    }
}
