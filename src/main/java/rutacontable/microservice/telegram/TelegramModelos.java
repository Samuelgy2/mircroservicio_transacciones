package rutacontable.microservice.telegram;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Subconjunto de los objetos de la Bot API de Telegram que usa el bot.
 * https://core.telegram.org/bots/api#available-types
 */
public final class TelegramModelos {

    private TelegramModelos() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Respuesta<T>(boolean ok, T result, String description) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Update(
            @JsonProperty("update_id") long updateId,
            Message message,
            @JsonProperty("callback_query") CallbackQuery callbackQuery) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Message(
            @JsonProperty("message_id") int messageId,
            Usuario from,
            Chat chat,
            String text) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Chat(long id) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Usuario(
            long id,
            @JsonProperty("first_name") String firstName,
            String username) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CallbackQuery(String id, Usuario from, Message message, String data) {
    }

    /** Boton de un teclado en linea. {@code data} llega de vuelta en el callback (maximo 64 bytes). */
    public record Boton(String texto, String data) {
    }
}
