package rutacontable.microservice.dto;

import java.math.BigDecimal;

/**
 * Totales de transacciones confirmadas: ingresos, gastos y saldo (ingresos - gastos).
 */
public record Resumen(
        BigDecimal ingresos,
        BigDecimal gastos,
        BigDecimal saldo,
        long cantidad
) {
}
