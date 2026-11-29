package rutacontable.microservice.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import rutacontable.microservice.exception.DataAccessLayerException;
import rutacontable.microservice.model.transaccion;
import rutacontable.microservice.repository.CategoriaRepository;
import rutacontable.microservice.telegram.AutorizacionTelegram;
import rutacontable.microservice.telegram.Formato;
import rutacontable.microservice.telegram.TelegramClient;
import rutacontable.microservice.telegram.TelegramException;
import rutacontable.microservice.telegram.TelegramProperties;

import java.util.Map;

/**
 * Avisa por Telegram a los chats autorizados de cada cambio en las transacciones,
 * venga de la API REST o del bot. No avisa al mismo chat que hizo el cambio.
 * <p>
 * Corre en segundo plano ({@code @Async}) y nunca lanza excepciones: si Telegram
 * no responde, el CRUD sigue funcionando y solo queda un WARN en el log.
 */
@Service
public class NotificacionService {

    private static final Logger log = LoggerFactory.getLogger(NotificacionService.class);

    private final TelegramProperties props;
    private final TelegramClient telegram;
    private final AutorizacionTelegram autorizacion;
    private final CategoriaRepository categorias;

    public NotificacionService(TelegramProperties props, TelegramClient telegram,
                               AutorizacionTelegram autorizacion, CategoriaRepository categorias) {
        this.props = props;
        this.telegram = telegram;
        this.autorizacion = autorizacion;
        this.categorias = categorias;
    }

    /**
     * @param evento 'creada', 'actualizada', 'anulada' o 'eliminada'
     */
    @Async
    public void notificar(String evento, transaccion t, Origen origen) {
        if (!props.activo() || autorizacion.chats().isEmpty()) {
            return;
        }
        String texto;
        try {
            texto = texto(evento, t, origen);
        } catch (DataAccessLayerException ex) {
            log.warn("No se pudo armar la notificacion de la transaccion id={}: {}", t.getId(), ex.getMessage());
            return;
        }
        for (Long chat : autorizacion.chats()) {
            if (chat.equals(origen.chatId())) {
                continue;
            }
            try {
                telegram.enviar(chat, texto, null);
            } catch (TelegramException ex) {
                log.warn("No se pudo notificar al chat {} el evento '{}' de la transaccion id={}: {}",
                        chat, evento, t.getId(), ex.getMessage());
            }
        }
        log.info("Notificacion '{}' de transaccion id={} enviada por Telegram", evento, t.getId());
    }

    private String texto(String evento, transaccion t, Origen origen) {
        String titulo = switch (evento) {
            case "creada" -> "🆕 Nueva transacción";
            case "actualizada" -> "✏️ Transacción editada";
            case "anulada" -> "🚫 Transacción anulada";
            case "eliminada" -> "🗑 Transacción eliminada";
            default -> "🔔 Transacción " + evento;
        };
        Map<Integer, String> nombres = categorias.nombres();
        return "<b>" + titulo + "</b> <i>por " + Formato.esc(origen.nombre()) + "</i>\n\n" + Formato.detalle(t, nombres);
    }
}
