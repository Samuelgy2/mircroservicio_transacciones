package rutacontable.microservice.telegram;

import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Conversaciones en curso por chat (asistente /nuevo y ediciones por confirmar).
 * Viven en memoria y vencen a los 10 minutos sin actividad; si el servicio se
 * reinicia, el usuario solo tiene que empezar de nuevo.
 */
@Component
public class SesionesBot {

    static final Duration DURACION = Duration.ofMinutes(10);

    enum Paso {
        NUEVO_TIPO, NUEVO_MONTO, NUEVO_CATEGORIA, NUEVO_METODO, NUEVO_DESCRIPCION, NUEVO_CONFIRMAR,
        EDITAR_VALOR, EDITAR_CONFIRMAR
    }

    static final class Sesion {
        Paso paso;
        // Borrador de transaccion nueva
        String tipo;
        BigDecimal monto;
        Integer categoriaId;
        String metodo;
        String descripcion;
        /** Creada con /gasto o /ingreso: al elegir la categoria se guarda sin mas preguntas. */
        boolean rapida;
        // Edicion pendiente
        Integer editarId;
        String editarCampo;
        /** Valor ya validado, en texto canonico (ver BotService#conCampo). "" = dejar vacio. */
        String editarValor;

        Instant vence;

        Sesion(Paso paso) {
            this.paso = paso;
        }
    }

    private final Map<Long, Sesion> sesiones = new ConcurrentHashMap<>();
    private final Clock reloj;

    public SesionesBot() {
        this(Clock.systemUTC());
    }

    SesionesBot(Clock reloj) {
        this.reloj = reloj;
    }

    Sesion obtener(long chatId) {
        Sesion s = sesiones.get(chatId);
        if (s == null) {
            return null;
        }
        if (reloj.instant().isAfter(s.vence)) {
            sesiones.remove(chatId, s);
            return null;
        }
        s.vence = reloj.instant().plus(DURACION);
        return s;
    }

    Sesion iniciar(long chatId, Paso paso) {
        Sesion s = new Sesion(paso);
        s.vence = reloj.instant().plus(DURACION);
        sesiones.put(chatId, s);
        // Limpieza perezosa de las vencidas para que el mapa no crezca.
        Instant ahora = reloj.instant();
        sesiones.entrySet().removeIf(e -> ahora.isAfter(e.getValue().vence));
        return s;
    }

    void terminar(long chatId) {
        sesiones.remove(chatId);
    }
}
