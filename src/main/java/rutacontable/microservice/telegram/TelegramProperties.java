package rutacontable.microservice.telegram;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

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
        webhookSecret = secretoTelegram(limpiar(webhookSecret));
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

    /**
     * Telegram solo acepta A-Z, a-z, 0-9, "_" y "-" (1 a 256 caracteres) en secret_token.
     * Un secreto con otros caracteres (por ejemplo, el base64 que genera Render) se
     * convierte en su SHA-256 en hexadecimal: se usa igual al registrar y al validar.
     */
    static String secretoTelegram(String secreto) {
        if (secreto.isEmpty() || secreto.matches("[A-Za-z0-9_-]{1,256}")) {
            return secreto;
        }
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(secreto.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 no disponible", ex);
        }
    }

    private static String limpiar(String s) {
        return s == null ? "" : s.trim();
    }
}
