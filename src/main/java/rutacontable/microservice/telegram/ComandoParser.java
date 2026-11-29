package rutacontable.microservice.telegram;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Convierte el texto de los mensajes en comandos y valores (montos, fechas, meses).
 * Sin estado: solo funciones puras, faciles de probar.
 */
public final class ComandoParser {

    /** @param nombre comando sin "/" ni "@bot", en minuscula
     *  @param resto  texto despues del comando, recortado
     *  @param args   resto separado por espacios */
    public record Comando(String nombre, String resto, List<String> args) {
    }

    static final List<String> MESES = List.of("enero", "febrero", "marzo", "abril", "mayo", "junio", "julio",
            "agosto", "septiembre", "octubre", "noviembre", "diciembre");

    private static final Pattern MILES_PUNTO = Pattern.compile("\\d{1,3}(\\.\\d{3})+");
    private static final Pattern MILES_COMA = Pattern.compile("\\d{1,3}(,\\d{3})+");
    private static final Pattern DECIMAL = Pattern.compile("\\d+([.,]\\d{1,2})?");
    private static final Pattern ABREVIADO = Pattern.compile("(\\d+(?:[.,]\\d+)?)(k|mil|m|millones?)");
    private static final Pattern FECHA_DMY = Pattern.compile("(\\d{1,2})/(\\d{1,2})(?:/(\\d{4}))?");
    private static final Pattern MES_ISO = Pattern.compile("(\\d{4})-(\\d{1,2})");
    private static final Pattern MES_NUM = Pattern.compile("(\\d{1,2})/(\\d{4})");

    private ComandoParser() {
    }

    public static Optional<Comando> parsear(String texto) {
        if (texto == null) {
            return Optional.empty();
        }
        String t = texto.trim();
        if (!t.startsWith("/") || t.length() < 2) {
            return Optional.empty();
        }
        String[] partes = t.split("\\s+", 2);
        String nombre = partes[0].substring(1);
        int arroba = nombre.indexOf('@');
        if (arroba >= 0) {
            nombre = nombre.substring(0, arroba);
        }
        String resto = partes.length > 1 ? partes[1].trim() : "";
        List<String> args = resto.isEmpty() ? List.of() : Arrays.asList(resto.split("\\s+"));
        return Optional.of(new Comando(nombre.toLowerCase(Locale.ROOT), resto, args));
    }

    /**
     * Acepta 45000, 45.000, 45,000, $45.000, 45000,50, 45k, 1.5m, 2 millones (sin espacio: 2millones).
     * @return el monto, o null si no es valido o no es positivo
     */
    public static BigDecimal monto(String texto) {
        if (texto == null) {
            return null;
        }
        String t = texto.trim().toLowerCase(Locale.ROOT).replace("$", "").replace(" ", "");
        if (t.isEmpty()) {
            return null;
        }
        BigDecimal valor;
        try {
            Matcher abreviado = ABREVIADO.matcher(t);
            if (abreviado.matches()) {
                BigDecimal base = new BigDecimal(abreviado.group(1).replace(',', '.'));
                String sufijo = abreviado.group(2);
                BigDecimal factor = sufijo.equals("k") || sufijo.equals("mil")
                        ? BigDecimal.valueOf(1_000) : BigDecimal.valueOf(1_000_000);
                valor = base.multiply(factor);
            } else if (MILES_PUNTO.matcher(t).matches()) {
                valor = new BigDecimal(t.replace(".", ""));
            } else if (MILES_COMA.matcher(t).matches()) {
                valor = new BigDecimal(t.replace(",", ""));
            } else if (DECIMAL.matcher(t).matches()) {
                valor = new BigDecimal(t.replace(',', '.'));
            } else {
                return null;
            }
        } catch (NumberFormatException ex) {
            return null;
        }
        if (valor.signum() <= 0) {
            return null;
        }
        valor = valor.stripTrailingZeros();
        if (valor.scale() < 0) {
            valor = valor.setScale(0);
        }
        return valor.scale() > 2 ? null : valor;
    }

    /** Acepta hoy, ayer, yyyy-MM-dd, d/M/yyyy y d/M (año actual). Null si no es valida. */
    public static LocalDate fecha(String texto, LocalDate hoy) {
        if (texto == null) {
            return null;
        }
        String t = normalizar(texto);
        if (t.equals("hoy")) {
            return hoy;
        }
        if (t.equals("ayer")) {
            return hoy.minusDays(1);
        }
        try {
            if (t.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) {
                String[] p = t.split("-");
                return LocalDate.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            }
            Matcher m = FECHA_DMY.matcher(t);
            if (m.matches()) {
                int anio = m.group(3) != null ? Integer.parseInt(m.group(3)) : hoy.getYear();
                return LocalDate.of(anio, Integer.parseInt(m.group(2)), Integer.parseInt(m.group(1)));
            }
        } catch (DateTimeException | NumberFormatException ex) {
            return null;
        }
        return null;
    }

    /**
     * Acepta "noviembre", "noviembre 2025", "nov", "2025-11", "11/2025". Vacio = mes actual.
     * Un mes sin año posterior al actual se toma del año anterior ("diciembre" en enero = diciembre pasado).
     * @return el mes, o null si no se entiende
     */
    public static YearMonth mes(String texto, YearMonth actual) {
        String t = texto == null ? "" : normalizar(texto);
        if (t.isEmpty()) {
            return actual;
        }
        try {
            Matcher iso = MES_ISO.matcher(t);
            if (iso.matches()) {
                return YearMonth.of(Integer.parseInt(iso.group(1)), Integer.parseInt(iso.group(2)));
            }
            Matcher num = MES_NUM.matcher(t);
            if (num.matches()) {
                return YearMonth.of(Integer.parseInt(num.group(2)), Integer.parseInt(num.group(1)));
            }
            String[] partes = t.split("\\s+");
            if (partes.length > 2 || partes[0].length() < 3) {
                return null;
            }
            int numeroMes = -1;
            for (int i = 0; i < MESES.size(); i++) {
                if (MESES.get(i).startsWith(partes[0])) {
                    numeroMes = i + 1;
                    break;
                }
            }
            if (numeroMes < 0) {
                return null;
            }
            if (partes.length == 2) {
                return YearMonth.of(Integer.parseInt(partes[1]), numeroMes);
            }
            YearMonth ym = YearMonth.of(actual.getYear(), numeroMes);
            return ym.isAfter(actual) ? ym.minusYears(1) : ym;
        } catch (DateTimeException | NumberFormatException ex) {
            return null;
        }
    }

    /** Minuscula y sin tildes, para comparar nombres de categorias. */
    public static String normalizar(String texto) {
        if (texto == null) {
            return "";
        }
        String sinTildes = Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "");
        return sinTildes.toLowerCase(Locale.ROOT).trim().replaceAll("\\s+", " ");
    }
}
