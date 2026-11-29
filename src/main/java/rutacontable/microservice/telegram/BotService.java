package rutacontable.microservice.telegram;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import rutacontable.microservice.dto.TransaccionRequest;
import rutacontable.microservice.exception.BadRequestException;
import rutacontable.microservice.exception.ConflictException;
import rutacontable.microservice.exception.DataAccessLayerException;
import rutacontable.microservice.exception.ResourceNotFoundException;
import rutacontable.microservice.model.transaccion;
import rutacontable.microservice.repository.CategoriaRepository;
import rutacontable.microservice.repository.CategoriaRepository.Categoria;
import rutacontable.microservice.service.Origen;
import rutacontable.microservice.service.TransaccionService;
import rutacontable.microservice.telegram.ComandoParser.Comando;
import rutacontable.microservice.telegram.SesionesBot.Paso;
import rutacontable.microservice.telegram.SesionesBot.Sesion;
import rutacontable.microservice.telegram.TelegramModelos.Boton;
import rutacontable.microservice.telegram.TelegramModelos.CallbackQuery;
import rutacontable.microservice.telegram.TelegramModelos.Message;
import rutacontable.microservice.telegram.TelegramModelos.Update;
import rutacontable.microservice.telegram.TelegramModelos.Usuario;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static rutacontable.microservice.telegram.Formato.dinero;
import static rutacontable.microservice.telegram.Formato.esc;

/**
 * Logica del bot: interpreta comandos y botones y los convierte en operaciones
 * del {@link TransaccionService}, que valida y escribe en la tabla real {@code transactions}.
 */
@Service
public class BotService {

    private static final Logger log = LoggerFactory.getLogger(BotService.class);

    /** Menu de comandos que se registra en Telegram. */
    public static final Map<String, String> COMANDOS = comandos();

    static final List<String> CAMPOS = List.of("monto", "fecha", "descripcion", "categoria", "metodo", "estado", "referencia");
    static final List<String> METODOS = List.of("efectivo", "transferencia", "tarjeta", "cheque");
    static final List<String> ESTADOS = List.of("confirmada", "pendiente", "anulada");
    private static final int ULTIMAS_DEFECTO = 5;
    private static final int ULTIMAS_MAX = 20;
    private static final int BUSCAR_MAX = 10;
    private static final DateTimeFormatter FECHA = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final TelegramClient telegram;
    private final TransaccionService transacciones;
    private final CategoriaRepository categorias;
    private final AutorizacionTelegram autorizacion;
    private final SesionesBot sesiones;
    private final ZoneId zona;

    public BotService(TelegramClient telegram,
                      TransaccionService transacciones,
                      CategoriaRepository categorias,
                      AutorizacionTelegram autorizacion,
                      SesionesBot sesiones,
                      @Value("${app.zona-horaria:America/Bogota}") String zona) {
        this.telegram = telegram;
        this.transacciones = transacciones;
        this.categorias = categorias;
        this.autorizacion = autorizacion;
        this.sesiones = sesiones;
        this.zona = ZoneId.of(zona);
    }

    /** Punto de entrada comun para long polling y webhook. Nunca lanza excepciones. */
    public void procesar(Update update) {
        try {
            if (update.callbackQuery() != null) {
                procesarCallback(update.callbackQuery());
            } else if (update.message() != null && update.message().text() != null) {
                procesarMensaje(update.message());
            }
        } catch (TelegramException ex) {
            log.warn("No se pudo responder en Telegram (update {}): {}", update.updateId(), ex.getMessage());
        } catch (RuntimeException ex) {
            log.error("Error inesperado procesando el update {}: {}", update.updateId(), ex.getMessage(), ex);
        }
    }

    // =====================================================================
    // Mensajes de texto
    // =====================================================================

    private void procesarMensaje(Message m) {
        long chat = m.chat().id();
        Optional<Comando> comando = ComandoParser.parsear(m.text());
        String nombreCmd = comando.map(Comando::nombre).orElse("");

        if (!autorizacion.autorizado(chat)) {
            log.warn("Chat no autorizado {} ({}) envio: {}", chat, nombre(m.from()), Formato.recortar(m.text(), 40));
            enviar(chat, "⛔ No estás autorizado para usar este bot.\n\nTu chat id es <code>" + chat
                    + "</code>. Pídele al administrador de Ruta contable que lo agregue.");
            return;
        }

        Origen origen = new Origen(chat, nombre(m.from()));
        try {
            if (comando.isPresent()) {
                ejecutarComando(chat, comando.get(), origen);
            } else {
                continuarSesion(chat, m.text().trim(), origen);
            }
        } catch (BadRequestException | ResourceNotFoundException | ConflictException ex) {
            enviar(chat, "⚠️ " + esc(ex.getMessage()));
        } catch (DataAccessLayerException ex) {
            enviar(chat, "❌ No pude acceder a la base de datos. Intenta de nuevo en un momento.");
        }
        log.debug("Comando '{}' procesado para chat {}", nombreCmd, chat);
    }

    private void ejecutarComando(long chat, Comando c, Origen origen) {
        switch (c.nombre()) {
            case "start", "ayuda", "help" -> enviar(chat, ayuda());
            case "id" -> enviar(chat, "Tu chat id es <code>" + chat + "</code>");
            case "cancelar" -> {
                sesiones.terminar(chat);
                enviar(chat, "❌ Operación cancelada.");
            }
            case "omitir" -> omitir(chat);
            case "gasto" -> crearRapida(chat, "gasto", c, origen);
            case "ingreso" -> crearRapida(chat, "ingreso", c, origen);
            case "nuevo" -> {
                sesiones.iniciar(chat, Paso.NUEVO_TIPO);
                enviar(chat, "🆕 <b>Nueva transacción</b>\n\n¿Qué vas a registrar?", List.of(
                        List.of(new Boton("💸 Gasto", "t:gasto"), new Boton("💰 Ingreso", "t:ingreso")),
                        List.of(new Boton("❌ Cancelar", "x"))));
            }
            case "ultimas" -> ultimas(chat, c);
            case "ver" -> ver(chat, c);
            case "buscar" -> buscar(chat, c);
            case "resumen" -> resumen(chat, c);
            case "editar" -> editar(chat, c);
            case "anular" -> confirmarAnular(chat, null, idObligatorio(c, "/anular 12"));
            case "eliminar" -> confirmarEliminar(chat, null, idObligatorio(c, "/eliminar 12"));
            default -> enviar(chat, "🤔 No conozco el comando /" + esc(c.nombre()) + ". Usa /ayuda.");
        }
    }

    private void continuarSesion(long chat, String texto, Origen origen) {
        Sesion s = sesiones.obtener(chat);
        if (s == null) {
            enviar(chat, "🤔 No entendí. Usa /ayuda para ver los comandos.");
            return;
        }
        switch (s.paso) {
            case NUEVO_MONTO -> {
                BigDecimal monto = ComandoParser.monto(texto);
                if (monto == null) {
                    enviar(chat, "⚠️ Monto inválido. Escribe solo el número, por ejemplo 45000, 45.000 o 45k.");
                    return;
                }
                s.monto = monto;
                s.paso = Paso.NUEVO_CATEGORIA;
                preguntarCategoria(chat, null, s);
            }
            case NUEVO_CATEGORIA -> {
                Coincidencia c = buscarCategoria(texto, categoriasDe(s.tipo));
                if (c == null) {
                    enviar(chat, "⚠️ No encontré esa categoría. Elige una de los botones.");
                    return;
                }
                elegirCategoria(chat, null, s, c.categoria().id(), origen);
            }
            case NUEVO_DESCRIPCION -> {
                s.descripcion = texto;
                confirmarNueva(chat, s);
            }
            case EDITAR_VALOR -> {
                transaccion t = transacciones.consultarPorId(s.editarId);
                s.editarValor = validarValor(s.editarCampo, texto, t);
                s.paso = Paso.EDITAR_CONFIRMAR;
                confirmarEdicion(chat, null, s, t);
            }
            default -> enviar(chat, "👆 Usa los botones del mensaje anterior, o /cancelar.");
        }
    }

    private void omitir(long chat) {
        Sesion s = sesiones.obtener(chat);
        if (s != null && s.paso == Paso.NUEVO_DESCRIPCION) {
            s.descripcion = null;
            confirmarNueva(chat, s);
        } else if (s != null && s.paso == Paso.EDITAR_VALOR
                && ("descripcion".equals(s.editarCampo) || "referencia".equals(s.editarCampo))) {
            transaccion t = transacciones.consultarPorId(s.editarId);
            s.editarValor = "";
            s.paso = Paso.EDITAR_CONFIRMAR;
            confirmarEdicion(chat, null, s, t);
        } else {
            enviar(chat, "No hay nada que omitir.");
        }
    }

    // ---------------------------- Crear ----------------------------

    /** /gasto 45000 arbitraje partido del sabado */
    private void crearRapida(long chat, String tipo, Comando c, Origen origen) {
        if (c.args().isEmpty()) {
            enviar(chat, "Uso: <code>/" + tipo + " 45000 categoría descripción</code>\n"
                    + "Ejemplo: <code>/" + tipo + " 45.000 arbitraje partido del sábado</code>\n"
                    + "O usa /nuevo para que te pregunte paso a paso.");
            return;
        }
        BigDecimal monto = ComandoParser.monto(c.args().get(0));
        if (monto == null) {
            enviar(chat, "⚠️ Monto inválido: <code>" + esc(c.args().get(0)) + "</code>. Ejemplos: 45000, 45.000, 45k.");
            return;
        }
        String resto = quitarPalabras(c.resto(), 1);
        Sesion s = sesiones.iniciar(chat, Paso.NUEVO_CATEGORIA);
        s.tipo = tipo;
        s.monto = monto;
        s.rapida = true;

        List<Categoria> candidatas = categoriasDe(tipo);
        Coincidencia coincidencia = buscarCategoria(resto, candidatas);
        if (coincidencia != null) {
            s.categoriaId = coincidencia.categoria().id();
            s.descripcion = vacioANull(coincidencia.restante());
            guardarNueva(chat, null, s, origen);
        } else if (candidatas.isEmpty()) {
            s.descripcion = vacioANull(resto);
            guardarNueva(chat, null, s, origen);
        } else {
            s.descripcion = vacioANull(resto);
            preguntarCategoria(chat, null, s);
        }
    }

    private void preguntarCategoria(long chat, Integer mensajeId, Sesion s) {
        List<List<Boton>> teclado = new ArrayList<>();
        List<Boton> fila = new ArrayList<>();
        for (Categoria cat : categoriasDe(s.tipo)) {
            fila.add(new Boton(cat.nombre(), "c:" + cat.id()));
            if (fila.size() == 2) {
                teclado.add(fila);
                fila = new ArrayList<>();
            }
        }
        if (!fila.isEmpty()) {
            teclado.add(fila);
        }
        teclado.add(List.of(new Boton("Sin categoría", "c:0"), new Boton("❌ Cancelar", "x")));
        mostrar(chat, mensajeId, Formato.tipo(s.tipo) + " de <b>" + dinero(s.monto) + "</b>\n\n🏷 ¿En qué categoría?", teclado);
    }

    private void elegirCategoria(long chat, Integer mensajeId, Sesion s, int categoriaId, Origen origen) {
        s.categoriaId = categoriaId == 0 ? null : categoriaId;
        if (s.rapida) {
            guardarNueva(chat, mensajeId, s, origen);
            return;
        }
        s.paso = Paso.NUEVO_METODO;
        List<List<Boton>> teclado = List.of(
                List.of(new Boton("💵 Efectivo", "m:efectivo"), new Boton("🏦 Transferencia", "m:transferencia")),
                List.of(new Boton("💳 Tarjeta", "m:tarjeta"), new Boton("🧾 Cheque", "m:cheque")),
                List.of(new Boton("Omitir", "m:-"), new Boton("❌ Cancelar", "x")));
        mostrar(chat, mensajeId, borrador(s) + "\n\n💳 ¿Método de pago?", teclado);
    }

    private void confirmarNueva(long chat, Sesion s) {
        s.paso = Paso.NUEVO_CONFIRMAR;
        enviar(chat, "Revisa la transacción:\n\n" + borrador(s), List.of(
                List.of(new Boton("✅ Guardar", "ok"), new Boton("❌ Cancelar", "x"))));
    }

    private void guardarNueva(long chat, Integer mensajeId, Sesion s, Origen origen) {
        TransaccionRequest req = new TransaccionRequest(s.tipo, s.monto, hoy(), s.descripcion, s.metodo,
                s.categoriaId, null, autorizacion.usuarioDe(chat).orElse(null), null, "confirmada");
        transaccion t = transacciones.crear(req, origen);
        sesiones.terminar(chat);
        mostrar(chat, mensajeId, "✅ <b>Transacción registrada</b>\n\n" + Formato.detalle(t, categorias.nombres()),
                List.of(List.of(new Boton("↩️ Anular", "an:" + t.getId()))));
    }

    private String borrador(Sesion s) {
        StringBuilder sb = new StringBuilder();
        sb.append(Formato.tipo(s.tipo)).append(" · <b>").append(dinero(s.monto)).append("</b>\n");
        sb.append("📅 hoy (").append(hoy().format(FECHA)).append(")\n");
        sb.append("🏷 ").append(esc(s.categoriaId == null ? "Sin categoría"
                : categorias.nombres().getOrDefault(s.categoriaId, "Categoría " + s.categoriaId)));
        if (s.metodo != null) {
            sb.append("\n💳 ").append(s.metodo);
        }
        if (s.descripcion != null) {
            sb.append("\n📝 ").append(esc(s.descripcion));
        }
        return sb.toString();
    }

    // ---------------------------- Consultar ----------------------------

    private void ultimas(long chat, Comando c) {
        int n = ULTIMAS_DEFECTO;
        if (!c.args().isEmpty()) {
            Integer pedido = parsearId(c.args().get(0));
            if (pedido == null) {
                enviar(chat, "Uso: <code>/ultimas 10</code>");
                return;
            }
            n = Math.min(pedido, ULTIMAS_MAX);
        }
        List<transaccion> lista = transacciones.ultimas(n);
        enviar(chat, lista.isEmpty() ? "No hay transacciones registradas."
                : "🧾 <b>Últimas " + lista.size() + " transacciones</b>\n\n" + lineas(lista)
                + "\n\n<i>Usa /ver id para ver el detalle.</i>");
    }

    private void ver(long chat, Comando c) {
        transaccion t = transacciones.consultarPorId(idObligatorio(c, "/ver 12"));
        enviar(chat, Formato.detalle(t, categorias.nombres()), accionesDe(t));
    }

    private void buscar(long chat, Comando c) {
        List<transaccion> lista = transacciones.buscar(c.resto(), BUSCAR_MAX);
        enviar(chat, lista.isEmpty() ? "🔎 Sin resultados para <i>" + esc(c.resto()) + "</i>."
                : "🔎 <b>Resultados para</b> <i>" + esc(c.resto()) + "</i>\n\n" + lineas(lista));
    }

    private void resumen(long chat, Comando c) {
        String arg = ComandoParser.normalizar(c.resto());
        if (List.of("todo", "total", "historial").contains(arg)) {
            enviar(chat, Formato.resumen(transacciones.resumen(), null));
            return;
        }
        YearMonth mes = ComandoParser.mes(arg, YearMonth.now(zona));
        if (mes == null) {
            enviar(chat, "⚠️ No entendí el mes. Ejemplos: <code>/resumen</code>, <code>/resumen octubre</code>, "
                    + "<code>/resumen 2026-10</code>, <code>/resumen todo</code>");
            return;
        }
        enviar(chat, Formato.resumen(transacciones.resumen(mes), mes));
    }

    private String lineas(List<transaccion> lista) {
        Map<Integer, String> nombres = categorias.nombres();
        StringBuilder sb = new StringBuilder();
        for (transaccion t : lista) {
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append(Formato.linea(t, nombres));
        }
        return sb.toString();
    }

    private List<List<Boton>> accionesDe(transaccion t) {
        List<Boton> fila = new ArrayList<>();
        fila.add(new Boton("✏️ Editar", "ed:" + t.getId()));
        if (!"anulada".equals(t.getEstado())) {
            fila.add(new Boton("🚫 Anular", "an:" + t.getId()));
        }
        fila.add(new Boton("🗑 Eliminar", "el:" + t.getId()));
        return List.of(fila);
    }

    // ---------------------------- Editar ----------------------------

    /** /editar 12 | /editar 12 monto | /editar 12 monto 50000 */
    private void editar(long chat, Comando c) {
        int id = idObligatorio(c, "/editar 12 monto 50000");
        transaccion t = transacciones.consultarPorId(id);
        if (c.args().size() == 1) {
            elegirCampo(chat, null, t);
            return;
        }
        String campo = campo(c.args().get(1));
        if (c.args().size() == 2) {
            pedirValor(chat, null, t, campo);
            return;
        }
        String texto = quitarPalabras(c.resto(), 2);
        Sesion s = sesiones.iniciar(chat, Paso.EDITAR_CONFIRMAR);
        s.editarId = id;
        s.editarCampo = campo;
        s.editarValor = validarValor(campo, texto, t);
        confirmarEdicion(chat, null, s, t);
    }

    private void elegirCampo(long chat, Integer mensajeId, transaccion t) {
        List<List<Boton>> teclado = new ArrayList<>();
        List<Boton> fila = new ArrayList<>();
        for (String campo : CAMPOS) {
            fila.add(new Boton(nombreCampo(campo), "ed:" + t.getId() + ":" + campo));
            if (fila.size() == 2) {
                teclado.add(fila);
                fila = new ArrayList<>();
            }
        }
        fila.add(new Boton("↩️ Nada", "nx"));
        teclado.add(fila);
        mostrar(chat, mensajeId, Formato.detalle(t, categorias.nombres()) + "\n\n✏️ ¿Qué quieres cambiar?", teclado);
    }

    private void pedirValor(long chat, Integer mensajeId, transaccion t, String campo) {
        Sesion s = sesiones.iniciar(chat, Paso.EDITAR_VALOR);
        s.editarId = t.getId();
        s.editarCampo = campo;
        String titulo = "✏️ <b>#" + t.getId() + "</b> · " + nombreCampo(campo)
                + " actual: <b>" + esc(mostrarValor(campo, valorActual(t, campo))) + "</b>\n\n";
        switch (campo) {
            case "categoria" -> {
                List<List<Boton>> teclado = new ArrayList<>();
                for (Categoria cat : categoriasDe(t.getTipo())) {
                    teclado.add(List.of(new Boton(cat.nombre(), "ev:" + cat.id())));
                }
                teclado.add(List.of(new Boton("Sin categoría", "ev:0"), new Boton("❌ Cancelar", "x")));
                mostrar(chat, mensajeId, titulo + "Elige la nueva categoría:", teclado);
            }
            case "metodo" -> mostrar(chat, mensajeId, titulo + "Elige el método de pago:", List.of(
                    List.of(new Boton("💵 Efectivo", "ev:efectivo"), new Boton("🏦 Transferencia", "ev:transferencia")),
                    List.of(new Boton("💳 Tarjeta", "ev:tarjeta"), new Boton("🧾 Cheque", "ev:cheque")),
                    List.of(new Boton("Ninguno", "ev:-"), new Boton("❌ Cancelar", "x"))));
            case "estado" -> mostrar(chat, mensajeId, titulo + "Elige el estado:", List.of(
                    List.of(new Boton("✅ Confirmada", "ev:confirmada"), new Boton("⏳ Pendiente", "ev:pendiente")),
                    List.of(new Boton("🚫 Anulada", "ev:anulada"), new Boton("❌ Cancelar", "x"))));
            default -> {
                String ayuda = switch (campo) {
                    case "monto" -> "Escribe el nuevo monto (ej. 50000 o 50.000).";
                    case "fecha" -> "Escribe la nueva fecha: hoy, ayer, 28/11/2026 o 2026-11-28.";
                    default -> "Escribe el nuevo texto, o /omitir para dejarlo vacío.";
                };
                mostrar(chat, mensajeId, titulo + ayuda, List.of(List.of(new Boton("❌ Cancelar", "x"))));
            }
        }
    }

    private void confirmarEdicion(long chat, Integer mensajeId, Sesion s, transaccion t) {
        s.paso = Paso.EDITAR_CONFIRMAR;
        String antes = mostrarValor(s.editarCampo, valorActual(t, s.editarCampo));
        String despues = mostrarValor(s.editarCampo, s.editarValor);
        mostrar(chat, mensajeId, "✏️ <b>Editar #" + t.getId() + "</b>\n\n" + nombreCampo(s.editarCampo) + ": "
                        + esc(antes) + " → <b>" + esc(despues) + "</b>\n\n¿Confirmas el cambio?",
                List.of(List.of(new Boton("✅ Guardar", "ok"), new Boton("❌ Cancelar", "x"))));
    }

    private void aplicarEdicion(long chat, int mensajeId, Sesion s, Origen origen) {
        transaccion t = transacciones.consultarPorId(s.editarId);
        transaccion actualizada = transacciones.actualizar(t.getId(), conCampo(t, s.editarCampo, s.editarValor), origen);
        sesiones.terminar(chat);
        telegram.editar(chat, mensajeId, "✏️ <b>Transacción actualizada</b>\n\n"
                + Formato.detalle(actualizada, categorias.nombres()), accionesDe(actualizada));
    }

    /**
     * Valida el texto escrito para un campo y lo deja en forma canonica:
     * monto "45000.5", fecha ISO, categoria id, metodo/estado en minuscula, "" = vacio.
     */
    String validarValor(String campo, String texto, transaccion t) {
        String v = texto == null ? "" : texto.trim();
        String n = ComandoParser.normalizar(v);
        return switch (campo) {
            case "monto" -> {
                BigDecimal monto = ComandoParser.monto(v);
                if (monto == null) {
                    throw new BadRequestException("Monto inválido: " + v);
                }
                yield monto.toPlainString();
            }
            case "fecha" -> {
                LocalDate fecha = ComandoParser.fecha(v, hoy());
                if (fecha == null) {
                    throw new BadRequestException("Fecha inválida: " + v + ". Usa hoy, ayer, 28/11/2026 o 2026-11-28");
                }
                yield fecha.toString();
            }
            case "categoria" -> {
                if (List.of("-", "ninguna", "sin categoria").contains(n)) {
                    yield "";
                }
                Coincidencia c = buscarCategoria(v, categoriasDe(t.getTipo()));
                if (c == null) {
                    throw new BadRequestException("No encontré la categoría '" + v + "'");
                }
                yield String.valueOf(c.categoria().id());
            }
            case "metodo" -> {
                if (List.of("-", "ninguno").contains(n)) {
                    yield "";
                }
                if (!METODOS.contains(n)) {
                    throw new BadRequestException("Método inválido. Usa: " + String.join(", ", METODOS));
                }
                yield n;
            }
            case "estado" -> {
                if (!ESTADOS.contains(n)) {
                    throw new BadRequestException("Estado inválido. Usa: " + String.join(", ", ESTADOS));
                }
                yield n;
            }
            default -> "-".equals(v) ? "" : v;
        };
    }

    /** Copia todos los campos de la transaccion y cambia solo uno (el PUT reemplaza todo). */
    static TransaccionRequest conCampo(transaccion t, String campo, String valor) {
        String v = valor == null || valor.isEmpty() ? null : valor;
        return new TransaccionRequest(
                t.getTipo(),
                "monto".equals(campo) ? new BigDecimal(v) : t.getMonto(),
                "fecha".equals(campo) ? LocalDate.parse(v) : t.getFecha(),
                "descripcion".equals(campo) ? v : t.getDescripcion(),
                "metodo".equals(campo) ? v : t.getMetodoPago(),
                "categoria".equals(campo) ? (v == null || "0".equals(v) ? null : Integer.valueOf(v)) : t.getCategoriaId(),
                "referencia".equals(campo) ? v : t.getReferencia(),
                t.getCreatedBy(),
                t.getIdSocio(),
                "estado".equals(campo) ? v : t.getEstado());
    }

    private static String valorActual(transaccion t, String campo) {
        Object v = switch (campo) {
            case "monto" -> t.getMonto().toPlainString();
            case "fecha" -> t.getFecha().toString();
            case "descripcion" -> t.getDescripcion();
            case "categoria" -> t.getCategoriaId();
            case "metodo" -> t.getMetodoPago();
            case "estado" -> t.getEstado();
            case "referencia" -> t.getReferencia();
            default -> null;
        };
        return v == null ? "" : v.toString();
    }

    private String mostrarValor(String campo, String valor) {
        if (valor == null || valor.isEmpty() || ("categoria".equals(campo) && "0".equals(valor))) {
            return "(vacío)";
        }
        return switch (campo) {
            case "monto" -> dinero(new BigDecimal(valor));
            case "fecha" -> LocalDate.parse(valor).format(FECHA);
            case "categoria" -> categorias.nombres().getOrDefault(Integer.valueOf(valor), "Categoría " + valor);
            default -> valor;
        };
    }

    private static String campo(String texto) {
        String n = ComandoParser.normalizar(texto);
        String campo = switch (n) {
            case "valor" -> "monto";
            case "desc" -> "descripcion";
            case "pago", "metodo_pago", "metodopago" -> "metodo";
            case "ref" -> "referencia";
            default -> n;
        };
        if (!CAMPOS.contains(campo)) {
            throw new BadRequestException("Campo inválido '" + texto + "'. Usa: " + String.join(", ", CAMPOS));
        }
        return campo;
    }

    private static String nombreCampo(String campo) {
        return switch (campo) {
            case "monto" -> "💲 Monto";
            case "fecha" -> "📅 Fecha";
            case "descripcion" -> "📝 Descripción";
            case "categoria" -> "🏷 Categoría";
            case "metodo" -> "💳 Método";
            case "estado" -> "📌 Estado";
            case "referencia" -> "🔖 Referencia";
            default -> campo;
        };
    }

    // ---------------------------- Anular / eliminar ----------------------------

    private void confirmarAnular(long chat, Integer mensajeId, int id) {
        transaccion t = transacciones.consultarPorId(id);
        mostrar(chat, mensajeId, Formato.detalle(t, categorias.nombres())
                        + "\n\n🚫 ¿Anular esta transacción? Seguirá en el historial, pero no cuenta en los totales.",
                List.of(List.of(new Boton("🚫 Sí, anular", "an!:" + id), new Boton("↩️ No", "nx"))));
    }

    private void confirmarEliminar(long chat, Integer mensajeId, int id) {
        transaccion t = transacciones.consultarPorId(id);
        mostrar(chat, mensajeId, Formato.detalle(t, categorias.nombres())
                        + "\n\n🗑 ¿Eliminar esta transacción? Se borra de Ruta contable y <b>no se puede deshacer</b>.",
                List.of(List.of(new Boton("🗑 Sí, eliminar", "el!:" + id), new Boton("↩️ No", "nx"))));
    }

    // =====================================================================
    // Botones (callback_query)
    // =====================================================================

    private void procesarCallback(CallbackQuery cb) {
        Message msg = cb.message();
        // Responder primero para que el boton deje de girar, pase lo que pase despues.
        telegram.responderCallback(cb.id(), null);
        if (msg == null || cb.data() == null) {
            return;
        }
        long chat = msg.chat().id();
        if (!autorizacion.autorizado(chat)) {
            log.warn("Callback de chat no autorizado {}", chat);
            return;
        }
        Origen origen = new Origen(chat, nombre(cb.from()));
        int mensajeId = msg.messageId();
        try {
            ejecutarCallback(chat, mensajeId, cb.data(), origen);
        } catch (BadRequestException | ResourceNotFoundException | ConflictException ex) {
            telegram.editar(chat, mensajeId, "⚠️ " + esc(ex.getMessage()), List.of());
        } catch (DataAccessLayerException ex) {
            telegram.editar(chat, mensajeId, "❌ No pude acceder a la base de datos. Intenta de nuevo.", List.of());
        }
    }

    private void ejecutarCallback(long chat, int mensajeId, String data, Origen origen) {
        String[] partes = data.split(":", 2);
        String accion = partes[0];
        String valor = partes.length > 1 ? partes[1] : "";
        switch (accion) {
            case "x" -> {
                sesiones.terminar(chat);
                telegram.editar(chat, mensajeId, "❌ Operación cancelada.", List.of());
            }
            case "nx" -> telegram.editar(chat, mensajeId, "👌 Sin cambios.", List.of());
            case "t" -> {
                Sesion s = sesionEn(chat, mensajeId, Paso.NUEVO_TIPO);
                if (s == null) {
                    return;
                }
                s.tipo = "ingreso".equals(valor) ? "ingreso" : "gasto";
                s.paso = Paso.NUEVO_MONTO;
                telegram.editar(chat, mensajeId, Formato.tipo(s.tipo)
                        + "\n\n✍️ Escribe el monto (ej. 45000, 45.000 o 45k).", List.of(List.of(new Boton("❌ Cancelar", "x"))));
            }
            case "c" -> {
                Sesion s = sesionEn(chat, mensajeId, Paso.NUEVO_CATEGORIA);
                if (s == null) {
                    return;
                }
                elegirCategoria(chat, mensajeId, s, Integer.parseInt(valor), origen);
            }
            case "m" -> {
                Sesion s = sesionEn(chat, mensajeId, Paso.NUEVO_METODO);
                if (s == null) {
                    return;
                }
                s.metodo = METODOS.contains(valor) ? valor : null;
                s.paso = Paso.NUEVO_DESCRIPCION;
                telegram.editar(chat, mensajeId, borrador(s) + "\n\n✍️ Escribe una descripción, o /omitir.",
                        List.of(List.of(new Boton("❌ Cancelar", "x"))));
            }
            case "ok" -> {
                Sesion s = sesiones.obtener(chat);
                if (s != null && s.paso == Paso.NUEVO_CONFIRMAR) {
                    guardarNueva(chat, mensajeId, s, origen);
                } else if (s != null && s.paso == Paso.EDITAR_CONFIRMAR) {
                    aplicarEdicion(chat, mensajeId, s, origen);
                } else {
                    vencida(chat, mensajeId);
                }
            }
            case "ed" -> {
                String[] p = valor.split(":", 2);
                transaccion t = transacciones.consultarPorId(Integer.parseInt(p[0]));
                if (p.length == 1) {
                    elegirCampo(chat, mensajeId, t);
                } else {
                    pedirValor(chat, mensajeId, t, campo(p[1]));
                }
            }
            case "ev" -> {
                Sesion s = sesionEn(chat, mensajeId, Paso.EDITAR_VALOR);
                if (s == null) {
                    return;
                }
                transaccion t = transacciones.consultarPorId(s.editarId);
                s.editarValor = "-".equals(valor) || "0".equals(valor) ? "" : valor;
                confirmarEdicion(chat, mensajeId, s, t);
            }
            case "an" -> confirmarAnular(chat, mensajeId, Integer.parseInt(valor));
            case "an!" -> {
                transaccion t = transacciones.anular(Integer.parseInt(valor), origen);
                telegram.editar(chat, mensajeId, "🚫 <b>Transacción anulada</b>\n\n"
                        + Formato.detalle(t, categorias.nombres()), List.of());
            }
            case "el" -> confirmarEliminar(chat, mensajeId, Integer.parseInt(valor));
            case "el!" -> {
                int id = Integer.parseInt(valor);
                try {
                    transacciones.eliminar(id, origen);
                    telegram.editar(chat, mensajeId, "🗑 Transacción #" + id + " eliminada.", List.of());
                } catch (ConflictException ex) {
                    telegram.editar(chat, mensajeId, "⚠️ " + esc(ex.getMessage()),
                            List.of(List.of(new Boton("🚫 Anular en su lugar", "an:" + id), new Boton("↩️ Dejarla", "nx"))));
                }
            }
            default -> log.warn("Callback desconocido '{}' en chat {}", data, chat);
        }
    }

    /** Sesion del chat si esta en el paso esperado; si no, avisa que el boton ya no sirve. */
    private Sesion sesionEn(long chat, int mensajeId, Paso esperado) {
        Sesion s = sesiones.obtener(chat);
        if (s == null || s.paso != esperado) {
            vencida(chat, mensajeId);
            return null;
        }
        return s;
    }

    private void vencida(long chat, int mensajeId) {
        telegram.editar(chat, mensajeId, "⌛ Esta operación ya venció o fue reemplazada. Empieza de nuevo.", List.of());
    }

    // =====================================================================
    // Utilidades
    // =====================================================================

    record Coincidencia(Categoria categoria, String restante) {
    }

    /**
     * Busca la categoria al inicio del texto: primero el nombre completo (el mas largo),
     * luego la primera palabra como prefijo unico de alguna palabra del nombre (minimo 3 letras).
     */
    static Coincidencia buscarCategoria(String texto, List<Categoria> candidatas) {
        String norm = ComandoParser.normalizar(texto);
        if (norm.isEmpty() || candidatas.isEmpty()) {
            return null;
        }
        Categoria mejor = null;
        int largoMejor = -1;
        for (Categoria c : candidatas) {
            String nombre = ComandoParser.normalizar(c.nombre());
            if ((norm.equals(nombre) || norm.startsWith(nombre + " ")) && nombre.length() > largoMejor) {
                mejor = c;
                largoMejor = nombre.length();
            }
        }
        if (mejor != null) {
            int palabras = ComandoParser.normalizar(mejor.nombre()).split(" ").length;
            return new Coincidencia(mejor, quitarPalabras(texto, palabras));
        }
        String primera = norm.split(" ")[0];
        if (primera.length() >= 3) {
            List<Categoria> encontradas = candidatas.stream()
                    .filter(c -> List.of(ComandoParser.normalizar(c.nombre()).split(" ")).stream()
                            .anyMatch(p -> p.startsWith(primera)))
                    .toList();
            if (encontradas.size() == 1) {
                return new Coincidencia(encontradas.get(0), quitarPalabras(texto, 1));
            }
        }
        return null;
    }

    private static String quitarPalabras(String texto, int n) {
        String[] partes = texto.trim().split("\\s+", n + 1);
        return partes.length > n ? partes[n].trim() : "";
    }

    private List<Categoria> categoriasDe(String tipo) {
        return categorias.listarActivas().stream().filter(c -> c.aplicaA(tipo)).toList();
    }

    private int idObligatorio(Comando c, String ejemplo) {
        Integer id = c.args().isEmpty() ? null : parsearId(c.args().get(0).replace("#", ""));
        if (id == null) {
            throw new BadRequestException("Indica el id de la transacción. Ejemplo: " + ejemplo);
        }
        return id;
    }

    private static Integer parsearId(String texto) {
        try {
            int n = Integer.parseInt(texto.trim());
            return n > 0 ? n : null;
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    private LocalDate hoy() {
        return LocalDate.now(zona);
    }

    private static String vacioANull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static String nombre(Usuario u) {
        if (u == null) {
            return "Telegram";
        }
        String n = u.firstName() != null ? u.firstName() : (u.username() != null ? "@" + u.username() : String.valueOf(u.id()));
        return n + " (Telegram)";
    }

    private void enviar(long chat, String html) {
        telegram.enviar(chat, html, null);
    }

    private void enviar(long chat, String html, List<List<Boton>> teclado) {
        telegram.enviar(chat, html, teclado);
    }

    /** Edita el mensaje del boton si lo hay; si no, envia uno nuevo. */
    private void mostrar(long chat, Integer mensajeId, String html, List<List<Boton>> teclado) {
        if (mensajeId != null) {
            telegram.editar(chat, mensajeId, html, teclado);
        } else {
            telegram.enviar(chat, html, teclado);
        }
    }

    private static String ayuda() {
        return """
                🤖 <b>Bot de transacciones de Ruta contable</b>

                <b>Registrar</b>
                /gasto 45000 arbitraje partido del sábado
                /ingreso 100.000 cuotas Juan Pérez
                /nuevo — paso a paso con botones

                <b>Consultar</b>
                /ultimas 10 — últimas transacciones
                /ver 12 — detalle con botones
                /buscar arbitraje — por descripción o referencia
                /resumen — mes actual (o /resumen octubre, /resumen todo)

                <b>Cambiar</b>
                /editar 12 monto 50000 — o /editar 12 y eliges
                /anular 12 — no cuenta en los totales
                /eliminar 12 — borra (pide confirmación)

                /cancelar — corta la operación en curso
                Montos: 45000, 45.000 o 45k.""";
    }

    private static Map<String, String> comandos() {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("gasto", "Registrar un gasto: /gasto 45000 categoría descripción");
        m.put("ingreso", "Registrar un ingreso: /ingreso 100000 categoría descripción");
        m.put("nuevo", "Registrar paso a paso con botones");
        m.put("ultimas", "Últimas transacciones");
        m.put("ver", "Ver una transacción: /ver 12");
        m.put("buscar", "Buscar por descripción o referencia");
        m.put("resumen", "Ingresos, gastos y saldo del mes");
        m.put("editar", "Editar una transacción: /editar 12");
        m.put("anular", "Anular una transacción: /anular 12");
        m.put("eliminar", "Eliminar una transacción: /eliminar 12");
        m.put("cancelar", "Cancelar la operación en curso");
        m.put("ayuda", "Ver todos los comandos");
        m.put("id", "Ver tu chat id");
        return m;
    }
}
