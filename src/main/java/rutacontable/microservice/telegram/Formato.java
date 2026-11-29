package rutacontable.microservice.telegram;

import rutacontable.microservice.dto.Resumen;
import rutacontable.microservice.model.transaccion;

import java.math.BigDecimal;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.Map;

/**
 * Textos del bot en HTML de Telegram (solo &lt;b&gt;, &lt;i&gt;, &lt;s&gt;, &lt;code&gt;).
 * Todo texto que viene de la base o del usuario pasa por {@link #esc(String)}.
 */
public final class Formato {

    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FECHA_CORTA = DateTimeFormatter.ofPattern("dd/MM");

    private Formato() {
    }

    public static String esc(String s) {
        if (s == null) {
            return "";
        }
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    /** Pesos colombianos: $45.000 o $45.000,50 */
    public static String dinero(BigDecimal valor) {
        DecimalFormatSymbols simbolos = new DecimalFormatSymbols();
        simbolos.setGroupingSeparator('.');
        simbolos.setDecimalSeparator(',');
        DecimalFormat formato = new DecimalFormat("#,##0.##", simbolos);
        String signo = valor.signum() < 0 ? "-" : "";
        return signo + "$" + formato.format(valor.abs());
    }

    public static String tipo(String tipo) {
        return "ingreso".equals(tipo) ? "💰 Ingreso" : "💸 Gasto";
    }

    public static String detalle(transaccion t, Map<Integer, String> categorias) {
        StringBuilder sb = new StringBuilder();
        sb.append("<b>#").append(t.getId()).append("</b> · ").append(tipo(t.getTipo()))
                .append(" · <b>").append(dinero(t.getMonto())).append("</b>\n");
        sb.append("📅 ").append(t.getFecha().format(FECHA));
        sb.append(" · 🏷 ").append(esc(categoria(t, categorias))).append('\n');
        if (t.getDescripcion() != null) {
            sb.append("📝 ").append(esc(t.getDescripcion())).append('\n');
        }
        if (t.getMetodoPago() != null) {
            sb.append("💳 ").append(esc(t.getMetodoPago())).append('\n');
        }
        if (t.getReferencia() != null) {
            sb.append("🔖 ").append(esc(t.getReferencia())).append('\n');
        }
        sb.append("Estado: ").append(estado(t.getEstado()));
        return sb.toString();
    }

    /** Una linea para listas; las anuladas salen tachadas. */
    public static String linea(transaccion t, Map<Integer, String> categorias) {
        String desc = t.getDescripcion() != null ? " · " + esc(recortar(t.getDescripcion(), 30)) : "";
        String texto = "#" + t.getId() + " · " + t.getFecha().format(FECHA_CORTA) + " · "
                + ("ingreso".equals(t.getTipo()) ? "💰" : "💸") + " " + dinero(t.getMonto())
                + " · " + esc(categoria(t, categorias)) + desc;
        if ("anulada".equals(t.getEstado())) {
            return "<s>" + texto + "</s> 🚫";
        }
        return "pendiente".equals(t.getEstado()) ? texto + " ⏳" : texto;
    }

    public static String resumen(Resumen r, YearMonth mes) {
        String titulo = mes == null ? "todo el historial"
                : ComandoParser.MESES.get(mes.getMonthValue() - 1) + " " + mes.getYear();
        return "📊 <b>Resumen de " + titulo + "</b>\n\n"
                + "💰 Ingresos: <b>" + dinero(r.ingresos()) + "</b>\n"
                + "💸 Gastos: <b>" + dinero(r.gastos()) + "</b>\n"
                + (r.saldo().signum() < 0 ? "🔴" : "🟢") + " Saldo: <b>" + dinero(r.saldo()) + "</b>\n\n"
                + "<i>" + r.cantidad() + " transacciones confirmadas</i>";
    }

    public static String estado(String estado) {
        return switch (estado == null ? "" : estado) {
            case "confirmada" -> "✅ confirmada";
            case "pendiente" -> "⏳ pendiente";
            case "anulada" -> "🚫 anulada";
            default -> esc(estado);
        };
    }

    private static String categoria(transaccion t, Map<Integer, String> categorias) {
        if (t.getCategoriaId() == null) {
            return "Sin categoría";
        }
        return categorias.getOrDefault(t.getCategoriaId(), "Categoría " + t.getCategoriaId());
    }

    public static String recortar(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max - 1) + "…";
    }
}
