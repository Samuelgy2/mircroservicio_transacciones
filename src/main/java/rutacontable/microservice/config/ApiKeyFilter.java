package rutacontable.microservice.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;

/**
 * Protege la API REST (/api/**, salvo el webhook de Telegram) con una clave en el header {@code X-API-Key}.
 * El microservicio escribe en la base real de Ruta contable, asi que en Render
 * API_KEY es obligatoria. Vacia = API abierta (solo para desarrollo local).
 * El webhook de Telegram tiene su propio secreto y no pasa por aqui.
 */
@Component
public class ApiKeyFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(ApiKeyFilter.class);
    static final String HEADER = "X-API-Key";
    private static final String RUTA_PROTEGIDA = "/api/";
    /** El webhook de Telegram se valida con su propio secreto. */
    private static final String RUTA_WEBHOOK = "/api/telegram/";

    private final byte[] clave;

    public ApiKeyFilter(@Value("${app.api-key:}") String clave) {
        this.clave = clave.trim().getBytes(StandardCharsets.UTF_8);
        if (this.clave.length == 0) {
            log.warn("API REST sin clave (API_KEY vacia): cualquiera puede modificar transacciones. Solo para desarrollo local.");
        }
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return clave.length == 0
                || "OPTIONS".equals(request.getMethod())
                || !request.getRequestURI().startsWith(RUTA_PROTEGIDA)
                || request.getRequestURI().startsWith(RUTA_WEBHOOK);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String recibida = request.getHeader(HEADER);
        if (recibida != null && MessageDigest.isEqual(clave, recibida.getBytes(StandardCharsets.UTF_8))) {
            chain.doFilter(request, response);
            return;
        }
        log.warn("401 en {} {}: falta o es incorrecta la cabecera {}", request.getMethod(), request.getRequestURI(), HEADER);
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("{\"timestamp\":\"" + LocalDateTime.now() + "\",\"status\":401,"
                + "\"error\":\"Unauthorized\",\"message\":\"Falta la cabecera " + HEADER + " o es incorrecta\","
                + "\"path\":\"" + request.getRequestURI().replace("\"", "") + "\"}");
    }
}
