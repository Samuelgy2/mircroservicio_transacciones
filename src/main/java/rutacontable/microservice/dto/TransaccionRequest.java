package rutacontable.microservice.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Cuerpo de las peticiones POST y PUT. El id y created_at los asigna la base de datos.
 */
public record TransaccionRequest(
        String tipo,
        BigDecimal monto,
        LocalDate fecha,
        String descripcion,
        String metodoPago,
        Integer categoriaId,
        String referencia,
        Integer createdBy,
        Integer idSocio,
        String estado
) {
}
