package rutacontable.microservice.telegram;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import rutacontable.microservice.dto.TransaccionRequest;
import rutacontable.microservice.exception.ConflictException;
import rutacontable.microservice.model.transaccion;
import rutacontable.microservice.repository.CategoriaRepository;
import rutacontable.microservice.repository.CategoriaRepository.Categoria;
import rutacontable.microservice.service.Origen;
import rutacontable.microservice.service.TransaccionService;
import rutacontable.microservice.telegram.TelegramModelos.Boton;
import rutacontable.microservice.telegram.TelegramModelos.CallbackQuery;
import rutacontable.microservice.telegram.TelegramModelos.Chat;
import rutacontable.microservice.telegram.TelegramModelos.Message;
import rutacontable.microservice.telegram.TelegramModelos.Update;
import rutacontable.microservice.telegram.TelegramModelos.Usuario;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class BotServiceTest {

    private static final long CHAT = 111L;
    private static final int USUARIO = 7;

    private TelegramClient telegram;
    private TransaccionService transacciones;
    private CategoriaRepository categorias;
    private BotService bot;

    @BeforeEach
    void setUp() {
        telegram = mock(TelegramClient.class);
        transacciones = mock(TransaccionService.class);
        categorias = mock(CategoriaRepository.class);
        when(categorias.listarActivas()).thenReturn(List.of(
                new Categoria(1, "Cuotas", "income"),
                new Categoria(2, "Arbitraje", "expense"),
                new Categoria(3, "Pago de uniformes", "expense")));
        when(categorias.nombres()).thenReturn(Map.of(1, "Cuotas", 2, "Arbitraje", 3, "Pago de uniformes"));
        TelegramProperties props = new TelegramProperties("token", "polling", "", "", "", CHAT + ":" + USUARIO);
        bot = new BotService(telegram, transacciones, categorias, new AutorizacionTelegram(props),
                new SesionesBot(), "America/Bogota");
    }

    @Test
    void chatNoAutorizadoNoTocaLaBase() {
        bot.procesar(mensaje(999L, "/gasto 1000 arbitraje"));
        verify(telegram).enviar(eq(999L), contains("No estás autorizado"), isNull());
        verify(transacciones, never()).crear(any(), any());
    }

    @Test
    void gastoRapidoReconoceCategoriaYDescripcion() {
        when(transacciones.crear(any(), any())).thenReturn(transaccion(10, "gasto", "45000", 2, USUARIO));

        bot.procesar(mensaje(CHAT, "/gasto 45.000 arbitraje partido del sábado"));

        ArgumentCaptor<TransaccionRequest> req = ArgumentCaptor.forClass(TransaccionRequest.class);
        ArgumentCaptor<Origen> origen = ArgumentCaptor.forClass(Origen.class);
        verify(transacciones).crear(req.capture(), origen.capture());
        assertEquals("gasto", req.getValue().tipo());
        assertEquals(new BigDecimal("45000"), req.getValue().monto());
        assertEquals(2, req.getValue().categoriaId());
        assertEquals("partido del sábado", req.getValue().descripcion());
        assertEquals(USUARIO, req.getValue().createdBy());
        assertEquals(CHAT, origen.getValue().chatId());
        verify(telegram).enviar(eq(CHAT), contains("Transacción registrada"), any());
    }

    @Test
    void categoriaPorPalabraDentroDelNombre() {
        when(transacciones.crear(any(), any())).thenReturn(transaccion(11, "gasto", "80000", 3, USUARIO));
        bot.procesar(mensaje(CHAT, "/gasto 80k uniformes camisetas nuevas"));
        ArgumentCaptor<TransaccionRequest> req = ArgumentCaptor.forClass(TransaccionRequest.class);
        verify(transacciones).crear(req.capture(), any());
        assertEquals(3, req.getValue().categoriaId());
        assertEquals("camisetas nuevas", req.getValue().descripcion());
    }

    @Test
    void sinCategoriaReconocidaPreguntaConBotonesYGuardaAlElegir() {
        when(transacciones.crear(any(), any())).thenReturn(transaccion(12, "gasto", "5000", 2, USUARIO));

        bot.procesar(mensaje(CHAT, "/gasto 5000 almuerzo"));
        verify(transacciones, never()).crear(any(), any());
        verify(telegram).enviar(eq(CHAT), contains("¿En qué categoría?"), any());

        bot.procesar(callback("c:2", 50));

        ArgumentCaptor<TransaccionRequest> req = ArgumentCaptor.forClass(TransaccionRequest.class);
        verify(transacciones).crear(req.capture(), any());
        assertEquals(2, req.getValue().categoriaId());
        assertEquals("almuerzo", req.getValue().descripcion());
        verify(telegram).editar(eq(CHAT), eq(50), contains("Transacción registrada"), any());
    }

    @Test
    void asistenteNuevoCompleto() {
        when(transacciones.crear(any(), any())).thenReturn(transaccion(13, "ingreso", "100000", 1, USUARIO));

        bot.procesar(mensaje(CHAT, "/nuevo"));
        bot.procesar(callback("t:ingreso", 60));
        bot.procesar(mensaje(CHAT, "100.000"));
        bot.procesar(callback("c:1", 61));
        bot.procesar(callback("m:transferencia", 61));
        bot.procesar(mensaje(CHAT, "Cuota de noviembre"));
        verify(transacciones, never()).crear(any(), any());
        bot.procesar(callback("ok", 62));

        ArgumentCaptor<TransaccionRequest> req = ArgumentCaptor.forClass(TransaccionRequest.class);
        verify(transacciones).crear(req.capture(), any());
        assertEquals("ingreso", req.getValue().tipo());
        assertEquals(new BigDecimal("100000"), req.getValue().monto());
        assertEquals(1, req.getValue().categoriaId());
        assertEquals("transferencia", req.getValue().metodoPago());
        assertEquals("Cuota de noviembre", req.getValue().descripcion());
    }

    @Test
    void eliminarPideConfirmacionYNoBorraHastaElBoton() {
        when(transacciones.consultarPorId(5)).thenReturn(transaccion(5, "gasto", "1000", 2, USUARIO));

        bot.procesar(mensaje(CHAT, "/eliminar 5"));
        verify(transacciones, never()).eliminar(anyInt(), any());
        verify(telegram).enviar(eq(CHAT), contains("no se puede deshacer"), any());

        bot.procesar(callback("el!:5", 70));
        verify(transacciones).eliminar(eq(5), any());
    }

    @Test
    void eliminarLigadaOfreceAnular() {
        doThrow(new ConflictException("La transaccion 5 esta vinculada a otros registros"))
                .when(transacciones).eliminar(eq(5), any());

        bot.procesar(callback("el!:5", 71));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<List<Boton>>> teclado = ArgumentCaptor.forClass(List.class);
        verify(telegram).editar(eq(CHAT), eq(71), contains("vinculada"), teclado.capture());
        assertEquals("an:5", teclado.getValue().get(0).get(0).data());
    }

    @Test
    void editarCambiaSoloElCampoYConservaElResto() {
        transaccion t = transaccion(3, "gasto", "45000", 2, USUARIO);
        t.setIdSocio(4);
        t.setReferencia("REF-1");
        when(transacciones.consultarPorId(3)).thenReturn(t);
        when(transacciones.actualizar(eq(3), any(), any())).thenReturn(t);

        bot.procesar(mensaje(CHAT, "/editar 3 monto 50k"));
        verify(transacciones, never()).actualizar(anyInt(), any(), any());
        verify(telegram).enviar(eq(CHAT), contains("¿Confirmas el cambio?"), any());

        bot.procesar(callback("ok", 80));

        ArgumentCaptor<TransaccionRequest> req = ArgumentCaptor.forClass(TransaccionRequest.class);
        verify(transacciones).actualizar(eq(3), req.capture(), any());
        assertEquals(new BigDecimal("50000"), req.getValue().monto());
        assertEquals(USUARIO, req.getValue().createdBy());
        assertEquals(4, req.getValue().idSocio());
        assertEquals("REF-1", req.getValue().referencia());
        assertEquals(2, req.getValue().categoriaId());
    }

    @Test
    void editarDescripcionConOmitirLaDejaVacia() {
        transaccion t = transaccion(3, "gasto", "45000", 2, USUARIO);
        t.setDescripcion("vieja");
        when(transacciones.consultarPorId(3)).thenReturn(t);
        when(transacciones.actualizar(eq(3), any(), any())).thenReturn(t);

        bot.procesar(mensaje(CHAT, "/editar 3 descripcion"));
        bot.procesar(mensaje(CHAT, "/omitir"));
        bot.procesar(callback("ok", 81));

        ArgumentCaptor<TransaccionRequest> req = ArgumentCaptor.forClass(TransaccionRequest.class);
        verify(transacciones).actualizar(eq(3), req.capture(), any());
        assertNull(req.getValue().descripcion());
    }

    @Test
    void botonViejoAvisaQueVencio() {
        bot.procesar(callback("ok", 90));
        verify(telegram).editar(eq(CHAT), eq(90), contains("venció"), any());
        verify(transacciones, never()).crear(any(), any());
    }

    @Test
    void montoInvalidoNoCrea() {
        bot.procesar(mensaje(CHAT, "/gasto mucho arbitraje"));
        verify(telegram).enviar(eq(CHAT), contains("Monto inválido"), isNull());
        verify(transacciones, never()).crear(any(), any());
    }

    @Test
    void erroresDeTelegramNoSePropagan() {
        doThrow(new TelegramException("sendMessage: caido")).when(telegram).enviar(anyLong(), anyString(), any());
        bot.procesar(mensaje(CHAT, "/ayuda"));
        assertTrue(true, "procesar no debe lanzar excepciones");
    }

    // ------------------------------------------------------------------

    private static Update mensaje(long chat, String texto) {
        return new Update(1, new Message(1, new Usuario(chat, "Samuel", null), new Chat(chat), texto), null);
    }

    private static Update callback(String data, int mensajeId) {
        Message msg = new Message(mensajeId, null, new Chat(CHAT), "x");
        return new Update(2, null, new CallbackQuery("cb", new Usuario(CHAT, "Samuel", null), msg, data));
    }

    private static transaccion transaccion(int id, String tipo, String monto, Integer categoria, Integer usuario) {
        transaccion t = new transaccion();
        t.setId(id);
        t.setTipo(tipo);
        t.setMonto(new BigDecimal(monto));
        t.setFecha(LocalDate.of(2026, 11, 28));
        t.setCategoriaId(categoria);
        t.setCreatedBy(usuario);
        t.setEstado("confirmada");
        return t;
    }
}
