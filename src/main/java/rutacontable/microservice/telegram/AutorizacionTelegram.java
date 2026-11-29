package rutacontable.microservice.telegram;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Lista blanca de chats que pueden usar el bot. Cada chat se asocia a un usuario
 * de Ruta contable (users.id), que queda como created_by de lo que registre.
 */
@Component
public class AutorizacionTelegram {

    private static final Logger log = LoggerFactory.getLogger(AutorizacionTelegram.class);

    private final Map<Long, Integer> usuarios;

    public AutorizacionTelegram(TelegramProperties props) {
        this.usuarios = Collections.unmodifiableMap(parsear(props.usuarios()));
        if (props.activo()) {
            log.info("Bot de Telegram: {} chat(s) autorizado(s)", usuarios.size());
        }
    }

    public boolean autorizado(long chatId) {
        return usuarios.containsKey(chatId);
    }

    public Optional<Integer> usuarioDe(long chatId) {
        return Optional.ofNullable(usuarios.get(chatId));
    }

    public Set<Long> chats() {
        return usuarios.keySet();
    }

    /** "chatId:userId,chatId:userId" -> mapa. Falla al arrancar si el formato es invalido. */
    static Map<Long, Integer> parsear(String texto) {
        Map<Long, Integer> mapa = new LinkedHashMap<>();
        if (texto == null || texto.isBlank()) {
            return mapa;
        }
        for (String par : texto.split(",")) {
            String p = par.trim();
            if (p.isEmpty()) {
                continue;
            }
            String[] partes = p.split(":");
            try {
                if (partes.length != 2) {
                    throw new NumberFormatException();
                }
                mapa.put(Long.parseLong(partes[0].trim()), Integer.parseInt(partes[1].trim()));
            } catch (NumberFormatException ex) {
                throw new IllegalStateException("app.telegram.usuarios invalido en '" + p
                        + "'. Formato esperado: chatId:userId,chatId:userId");
            }
        }
        return mapa;
    }
}
