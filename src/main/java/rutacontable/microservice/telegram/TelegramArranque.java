package rutacontable.microservice.telegram;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import rutacontable.microservice.telegram.TelegramModelos.Update;

/**
 * Conecta el bot al arrancar segun {@code app.telegram.modo}:
 * <ul>
 *   <li>polling: un hilo virtual pide mensajes con long polling (sirve en local, sin URL publica).</li>
 *   <li>webhook: registra la URL publica en Telegram; los mensajes llegan a
 *       {@link TelegramWebhookController} y despiertan el servicio dormido en Render.</li>
 * </ul>
 */
@Component
public class TelegramArranque {

    private static final Logger log = LoggerFactory.getLogger(TelegramArranque.class);
    static final String RUTA_WEBHOOK = "/api/telegram/webhook";
    private static final int TIMEOUT_POLLING_SEG = 25;

    private final TelegramProperties props;
    private final TelegramClient telegram;
    private final BotService bot;
    private volatile boolean activo;
    private Thread hilo;

    public TelegramArranque(TelegramProperties props, TelegramClient telegram, BotService bot) {
        this.props = props;
        this.telegram = telegram;
        this.bot = bot;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void iniciar() {
        if (!props.activo()) {
            log.info("Bot de Telegram apagado (sin TELEGRAM_TOKEN o modo off)");
            return;
        }
        if (props.webhook()) {
            registrarWebhook();
        } else if (props.polling()) {
            activo = true;
            hilo = Thread.ofVirtual().name("telegram-polling").start(this::bucle);
        } else {
            log.error("app.telegram.modo='{}' no es valido: use polling, webhook u off", props.modo());
        }
    }

    private void registrarWebhook() {
        if (props.webhookUrl().isEmpty() || props.webhookSecret().isEmpty()) {
            log.error("Modo webhook sin TELEGRAM_WEBHOOK_URL (o RENDER_EXTERNAL_URL) o sin TELEGRAM_WEBHOOK_SECRET: el bot no recibira mensajes");
            return;
        }
        try {
            telegram.configurarWebhook(props.webhookUrl() + RUTA_WEBHOOK, props.webhookSecret());
            telegram.configurarComandos(BotService.COMANDOS);
            log.info("Bot de Telegram en modo webhook: {}{}", props.webhookUrl(), RUTA_WEBHOOK);
        } catch (TelegramException ex) {
            log.error("No se pudo registrar el webhook de Telegram: {}", ex.getMessage());
        }
    }

    private void bucle() {
        try {
            // Con un webhook registrado, getUpdates responde 409: se quita primero.
            telegram.borrarWebhook();
            telegram.configurarComandos(BotService.COMANDOS);
            log.info("Bot de Telegram en modo long polling");
        } catch (TelegramException ex) {
            log.warn("No se pudo preparar el bot de Telegram: {}", ex.getMessage());
        }
        long offset = 0;
        while (activo) {
            try {
                for (Update u : telegram.obtenerUpdates(offset, TIMEOUT_POLLING_SEG)) {
                    offset = u.updateId() + 1;
                    bot.procesar(u);
                }
            } catch (TelegramException ex) {
                if (!activo) {
                    break;
                }
                log.warn("Fallo el long polling de Telegram: {}. Reintento en 5 s", ex.getMessage());
                try {
                    Thread.sleep(5_000);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        log.info("Long polling de Telegram detenido");
    }

    @PreDestroy
    public void detener() {
        activo = false;
        if (hilo != null) {
            hilo.interrupt();
        }
    }
}
