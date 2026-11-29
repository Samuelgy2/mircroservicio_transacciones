package rutacontable.microservice.service;

import rutacontable.microservice.dto.TransaccionRequest;
import rutacontable.microservice.exception.BadRequestException;
import rutacontable.microservice.exception.ResourceNotFoundException;
import rutacontable.microservice.model.transaccion;
import rutacontable.microservice.repository.TransaccionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TransaccionServiceTest {

    private TransaccionRepository repository;
    private NotificacionService notificaciones;
    private TransaccionService service;

    @BeforeEach
    void setUp() {
        repository = mock(TransaccionRepository.class);
        notificaciones = mock(NotificacionService.class);
        service = new TransaccionService(repository, notificaciones, 100);
    }

    private static TransaccionRequest valida() {
        return new TransaccionRequest(" Gasto ", new BigDecimal("50000.00"), LocalDate.of(2026, 11, 24),
                "  ", "TARJETA", 1, "", null, 7, null);
    }

    private static TransaccionRequest conMonto(String monto) {
        return new TransaccionRequest("gasto", new BigDecimal(monto), LocalDate.now(),
                null, null, null, null, null, null, null);
    }

    @Test
    void normalizaEnumsVaciosYEstadoPorDefecto() {
        TransaccionRequest r = service.validarYNormalizar(valida());
        assertEquals("gasto", r.tipo());
        assertEquals("tarjeta", r.metodoPago());
        assertEquals("confirmada", r.estado());
        assertNull(r.descripcion());
        assertNull(r.referencia());
    }

    @Test
    void rechazaCamposObligatoriosYValoresInvalidos() {
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(null));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(
                new TransaccionRequest(null, BigDecimal.TEN, LocalDate.now(), null, null, null, null, null, null, null)));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(
                new TransaccionRequest("prestamo", BigDecimal.TEN, LocalDate.now(), null, null, null, null, null, null, null)));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(
                new TransaccionRequest("gasto", BigDecimal.TEN, null, null, null, null, null, null, null, null)));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(
                new TransaccionRequest("gasto", BigDecimal.TEN, LocalDate.now(), null, "bitcoin", null, null, null, null, null)));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(
                new TransaccionRequest("gasto", BigDecimal.TEN, LocalDate.now(), null, null, null, null, null, null, "borrada")));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(
                new TransaccionRequest("gasto", BigDecimal.TEN, LocalDate.now(), null, null, 0, null, null, null, null)));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(
                new TransaccionRequest("gasto", BigDecimal.TEN, LocalDate.now(), null, null, null, "x".repeat(256), null, null, null)));
    }

    @Test
    void validaRangoYDecimalesDelMonto() {
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(conMonto("0")));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(conMonto("-5")));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(conMonto("10.123")));
        assertThrows(BadRequestException.class, () -> service.validarYNormalizar(conMonto("10000000000000")));
        service.validarYNormalizar(conMonto("9999999999999.99"));
    }

    @Test
    void crearInsertaDevuelveYNotifica() {
        transaccion t = new transaccion();
        t.setId(40);
        when(repository.insert(any())).thenReturn(40);
        when(repository.findById(40)).thenReturn(Optional.of(t));

        assertSame(t, service.crear(valida()));
        verify(notificaciones).notificar("creada", t, Origen.API);
    }

    @Test
    void crearInvalidoNoTocaLaBd() {
        assertThrows(BadRequestException.class, () -> service.crear(conMonto("0")));
        verifyNoInteractions(repository, notificaciones);
    }

    @Test
    void actualizarInexistenteDa404SinNotificar() {
        when(repository.update(anyInt(), any())).thenReturn(0);
        assertThrows(ResourceNotFoundException.class, () -> service.actualizar(99, valida()));
        verify(notificaciones, never()).notificar(any(), any(), any());
    }

    @Test
    void eliminarNotificaConLosDatosPrevios() {
        transaccion t = new transaccion();
        t.setId(5);
        when(repository.findById(5)).thenReturn(Optional.of(t));
        when(repository.deleteById(5)).thenReturn(1);

        service.eliminar(5);
        verify(notificaciones).notificar("eliminada", t, Origen.API);
    }

    @Test
    void eliminarInexistenteDa404() {
        when(repository.findById(5)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.eliminar(5));
        verify(repository, never()).deleteById(anyInt());
    }
}
