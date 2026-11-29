package rutacontable.microservice.telegram;

import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.http.client.BufferingClientHttpRequestFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import rutacontable.microservice.telegram.TelegramModelos.Boton;
import rutacontable.microservice.telegram.TelegramModelos.Message;
import rutacontable.microservice.telegram.TelegramModelos.Respuesta;
import rutacontable.microservice.telegram.TelegramModelos.Update;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Cliente HTTP minimo de la Bot API de Telegram, sin librerias externas.
 * El token va en la URL, asi que todo mensaje de error pasa por {@link #sanitizar(String)}.
 */
@Component
public class TelegramClient {

    private static final ParameterizedTypeReference<Respuesta<Object>> OBJETO = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<Respuesta<Message>> MENSAJE = new ParameterizedTypeReference<>() {
    };
    private static final ParameterizedTypeReference<Respuesta<List<Update>>> UPDATES = new ParameterizedTypeReference<>() {
    };

    private final RestClient rest;
    private final String token;

    public TelegramClient(TelegramProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofSeconds(10));
        // Mayor que el timeout del long polling (25 s).
        factory.setReadTimeout(Duration.ofSeconds(40));
        this.token = props.token();
        this.rest = RestClient.builder()
                // Bufferizado: envia Content-Length en vez de "chunked", que algunos servidores no aceptan.
                .requestFactory(new BufferingClientHttpRequestFactory(factory))
                .baseUrl(props.apiUrl() + "/bot" + props.token())
                .build();
    }

    /** Long polling: espera hasta {@code timeoutSeg} segundos por mensajes nuevos. */
    public List<Update> obtenerUpdates(long offset, int timeoutSeg) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("offset", offset);
        body.put("timeout", timeoutSeg);
        body.put("allowed_updates", List.of("message", "callback_query"));
        List<Update> updates = post("getUpdates", body, UPDATES);
        return updates != null ? updates : List.of();
    }

    /** @return id del mensaje enviado */
    public int enviar(long chatId, String html, List<List<Boton>> teclado) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("text", html);
        body.put("parse_mode", "HTML");
        body.put("link_preview_options", Map.of("is_disabled", true));
        if (teclado != null && !teclado.isEmpty()) {
            body.put("reply_markup", tecladoJson(teclado));
        }
        Message enviado = post("sendMessage", body, MENSAJE);
        return enviado != null ? enviado.messageId() : 0;
    }

    /** Reemplaza el texto (y los botones) de un mensaje ya enviado. */
    public void editar(long chatId, int messageId, String html, List<List<Boton>> teclado) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("chat_id", chatId);
        body.put("message_id", messageId);
        body.put("text", html);
        body.put("parse_mode", "HTML");
        body.put("link_preview_options", Map.of("is_disabled", true));
        body.put("reply_markup", tecladoJson(teclado != null ? teclado : List.of()));
        post("editMessageText", body, OBJETO);
    }

    /** Quita el "cargando" del boton pulsado. */
    public void responderCallback(String callbackId, String texto) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("callback_query_id", callbackId);
        if (texto != null) {
            body.put("text", texto);
        }
        post("answerCallbackQuery", body, OBJETO);
    }

    public void borrarWebhook() {
        post("deleteWebhook", Map.of("drop_pending_updates", false), OBJETO);
    }

    public void configurarWebhook(String url, String secreto) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("url", url);
        body.put("secret_token", secreto);
        body.put("allowed_updates", List.of("message", "callback_query"));
        post("setWebhook", body, OBJETO);
    }

    /** Menu de comandos que Telegram muestra al escribir "/". */
    public void configurarComandos(Map<String, String> comandos) {
        List<Map<String, String>> lista = comandos.entrySet().stream()
                .map(e -> Map.of("command", e.getKey(), "description", e.getValue()))
                .toList();
        post("setMyCommands", Map.of("commands", lista), OBJETO);
    }

    private static Map<String, Object> tecladoJson(List<List<Boton>> teclado) {
        List<List<Map<String, String>>> filas = teclado.stream()
                .map(fila -> fila.stream()
                        .map(b -> Map.of("text", b.texto(), "callback_data", b.data()))
                        .toList())
                .toList();
        return Map.of("inline_keyboard", filas);
    }

    private <T> T post(String metodo, Map<String, Object> body, ParameterizedTypeReference<Respuesta<T>> tipo) {
        Respuesta<T> respuesta;
        try {
            respuesta = rest.post()
                    .uri("/" + metodo)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(tipo);
        } catch (RestClientException ex) {
            throw new TelegramException(metodo + ": " + sanitizar(ex.getMessage()));
        }
        if (respuesta == null || !respuesta.ok()) {
            throw new TelegramException(metodo + ": " + (respuesta == null ? "sin respuesta" : respuesta.description()));
        }
        return respuesta.result();
    }

    String sanitizar(String mensaje) {
        String m = String.valueOf(mensaje);
        if (!token.isEmpty()) {
            m = m.replace(token, "***");
        }
        return m.length() > 300 ? m.substring(0, 300) + "..." : m;
    }
}
