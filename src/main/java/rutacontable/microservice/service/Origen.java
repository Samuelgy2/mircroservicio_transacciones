package rutacontable.microservice.service;

/**
 * Quien hizo el cambio: la API REST o un chat de Telegram.
 * Sirve para no notificar al mismo chat que hizo el cambio.
 *
 * @param chatId chat de Telegram, o null si vino de la API REST
 * @param nombre nombre para mostrar en las notificaciones
 */
public record Origen(Long chatId, String nombre) {

    public static final Origen API = new Origen(null, "API REST");
}
