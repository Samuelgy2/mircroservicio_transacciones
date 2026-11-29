package rutacontable.microservice.telegram;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuracion del bot ({@code app.telegram.*}).
 *
 * @param token         token de @BotFather. Vacio = bot apagado.
 * @param modo          polling (local, sin URL publica), webhook (Render) u off
 * @param webhookSecret secreto que Telegram envia en el header X-Telegram-Bot-Api-Secret-Token
 * @param webhookUrl    URL publica del servicio (en Render: RENDER_EXTERNAL_URL)
 * @param apiUrl        base de la API de Telegram (se cambia solo en pruebas)
 * @param usuarios      chats autorizados: "chatId:userId,chatId:userId" (userId = users.id de Ruta contable)
 */
@ConfigurationProperties(prefix = "app.telegram")
public record TelegramProperties(
        String token,
        String modo,
        String webhookSecret,
        String webhookUrl,
        String apiUrl,
        String usuarios) {

    public TelegramProperties {
        token = limpiar(token);
        modo = limpiar(modo).isEmpty() ? "polling" : modo.trim().toLowerCase();
        webhookSecret = limpiar(webhookSecret);
        webhookUrl = limpiar(webhookUrl).replaceAll("/+$", "");
        apiUrl = limpiar(apiUrl).isEmpty() ? "https://api.telegram.org" : apiUrl.trim().replaceAll("/+$", "");
        usuarios = limpiar(usuarios);
    }

    public boolean activo() {
        return !token.isEmpty() && !"off".equals(modo);
    }

    public boolean polling() {
        return activo() && "polling".equals(modo);
    }

    public boolean webhook() {
        return activo() && "webhook".equals(modo);
    }

    private static String limpiar(String s) {
        return s == null ? "" : s.trim();
    }
}
