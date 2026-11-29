package rutacontable.microservice.telegram;

import org.junit.jupiter.api.Test;
import rutacontable.microservice.telegram.ComandoParser.Comando;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ComandoParserTest {

    @Test
    void parseaComandoConArgumentosYQuitaElNombreDelBot() {
        Comando c = ComandoParser.parsear("/Gasto@RutaBot  45000   arbitraje sábado").orElseThrow();
        assertEquals("gasto", c.nombre());
        assertEquals("45000   arbitraje sábado", c.resto());
        assertEquals(List.of("45000", "arbitraje", "sábado"), c.args());
    }

    @Test
    void textoSinBarraNoEsComando() {
        assertTrue(ComandoParser.parsear("hola").isEmpty());
        assertTrue(ComandoParser.parsear("/").isEmpty());
    }

    @Test
    void montosEnFormatosComunes() {
        Map<String, String> casos = Map.of(
                "45000", "45000",
                "45.000", "45000",
                "$1.250.000", "1250000",
                "45,000", "45000",
                "45000,50", "45000.5",
                "45k", "45000",
                "1.5m", "1500000",
                "2millones", "2000000");
        casos.forEach((texto, esperado) ->
                assertEquals(new BigDecimal(esperado), ComandoParser.monto(texto), texto));
    }

    @Test
    void montosInvalidos() {
        for (String t : List.of("", "abc", "0", "-5", "45.0001", "4.5.6", "1,2,3")) {
            assertNull(ComandoParser.monto(t), t);
        }
    }

    @Test
    void fechas() {
        LocalDate hoy = LocalDate.of(2026, 11, 28);
        assertEquals(hoy, ComandoParser.fecha("Hoy", hoy));
        assertEquals(LocalDate.of(2026, 11, 27), ComandoParser.fecha("ayer", hoy));
        assertEquals(LocalDate.of(2026, 10, 5), ComandoParser.fecha("2026-10-05", hoy));
        assertEquals(LocalDate.of(2025, 3, 1), ComandoParser.fecha("1/3/2025", hoy));
        assertEquals(LocalDate.of(2026, 2, 14), ComandoParser.fecha("14/2", hoy));
        assertNull(ComandoParser.fecha("31/2/2026", hoy));
        assertNull(ComandoParser.fecha("mañana", hoy));
    }

    @Test
    void meses() {
        YearMonth actual = YearMonth.of(2026, 3);
        assertEquals(actual, ComandoParser.mes("", actual));
        assertEquals(YearMonth.of(2026, 2), ComandoParser.mes("febrero", actual));
        assertEquals(YearMonth.of(2025, 11), ComandoParser.mes("nov", actual), "un mes futuro es del año pasado");
        assertEquals(YearMonth.of(2024, 10), ComandoParser.mes("Octubre 2024", actual));
        assertEquals(YearMonth.of(2025, 12), ComandoParser.mes("2025-12", actual));
        assertEquals(YearMonth.of(2025, 7), ComandoParser.mes("7/2025", actual));
        assertNull(ComandoParser.mes("ma", actual));
        assertNull(ComandoParser.mes("brumario", actual));
    }

    @Test
    void normalizaTildesYEspacios() {
        assertEquals("cuota mensual", ComandoParser.normalizar("  Cuóta   MENSUAL "));
    }

    @Test
    void secretoDelWebhookQuedaEnFormatoTelegram() {
        assertEquals("abc_DEF-123", TelegramProperties.secretoTelegram("abc_DEF-123"));
        String convertido = TelegramProperties.secretoTelegram("a+b/c=");
        assertTrue(convertido.matches("[0-9a-f]{64}"), convertido);
        assertEquals(convertido, TelegramProperties.secretoTelegram("a+b/c="), "debe ser estable");
    }

    @Test
    void autorizacionParseaPares() {
        assertEquals(Map.of(111L, 1, -222L, 7), AutorizacionTelegram.parsear("111:1, -222:7,"));
        assertTrue(AutorizacionTelegram.parsear("").isEmpty());
        assertThrows(IllegalStateException.class, () -> AutorizacionTelegram.parsear("111"));
        assertThrows(IllegalStateException.class, () -> AutorizacionTelegram.parsear("abc:1"));
    }
}
