package rutacontable.microservice.telegram;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import rutacontable.microservice.telegram.TelegramModelos.Update;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Recibe los mensajes del bot en modo webhook. Solo acepta peticiones que traen
 * el secreto configurado en el header que Telegram envia en cada llamada.
 */
@RestController
public class TelegramWebhookController {

    private static final Logger log = LoggerFactory.getLogger(TelegramWebhookController.class);
    static final String HEADER_SECRETO = "X-Telegram-Bot-Api-Secret-Token";

    private final TelegramProperties props;
    private final BotService bot;

    public TelegramWebhookController(TelegramProperties props, BotService bot) {
        this.props = props;
        this.bot = bot;
    }

    @PostMapping(TelegramArranque.RUTA_WEBHOOK)
    public ResponseEntity<Void> recibir(@RequestHeader(value = HEADER_SECRETO, required = false) String secreto,
                                        @RequestBody Update update) {
        if (!props.webhook()) {
            return ResponseEntity.notFound().build();
        }
        if (!secretoValido(secreto)) {
            log.warn("Webhook de Telegram rechazado: secreto ausente o incorrecto");
            return ResponseEntity.status(401).build();
        }
        bot.procesar(update);
        return ResponseEntity.ok().build();
    }

    private boolean secretoValido(String recibido) {
        if (props.webhookSecret().isEmpty() || recibido == null) {
            return false;
        }
        // Comparacion en tiempo constante.
        return MessageDigest.isEqual(props.webhookSecret().getBytes(StandardCharsets.UTF_8),
                recibido.getBytes(StandardCharsets.UTF_8));
    }
}
