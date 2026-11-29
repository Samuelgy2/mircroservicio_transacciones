package rutacontable.microservice.service;

import rutacontable.microservice.dto.PageResponse;
import rutacontable.microservice.dto.Resumen;
import rutacontable.microservice.dto.TransaccionRequest;
import rutacontable.microservice.exception.BadRequestException;
import rutacontable.microservice.exception.ResourceNotFoundException;
import rutacontable.microservice.model.transaccion;
import rutacontable.microservice.repository.TransaccionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.YearMonth;
import java.util.List;
import java.util.Set;

/**
 * Logica de negocio del CRUD de transacciones.
 * <p>
 * Sin {@code @Transactional}: cada operacion es una sola sentencia SQL (auto-commit),
 * y asi las validaciones se ejecutan antes de pedir una conexion a la BD.
 * Con {@code @Transactional} la conexion se abria al entrar al metodo, y un
 * parametro invalido respondia 500 en vez de 400 si la BD no estaba disponible.
 */
@Service
public class TransaccionService {

    private static final Logger log = LoggerFactory.getLogger(TransaccionService.class);

    static final Set<String> TIPOS = Set.of("ingreso", "gasto");
    static final Set<String> METODOS_PAGO = Set.of("efectivo", "transferencia", "tarjeta", "cheque");
    static final Set<String> ESTADOS = Set.of("pendiente", "confirmada", "anulada");
    /** DECIMAL(15,2): hasta 13 digitos enteros. */
    private static final BigDecimal MONTO_MAXIMO = new BigDecimal("9999999999999.99");
    private static final int REFERENCIA_MAX = 255;

    private final TransaccionRepository repository;
    private final NotificacionService notificaciones;
    private final int tamanoMaximo;

    public TransaccionService(TransaccionRepository repository,
                              NotificacionService notificaciones,
                              @Value("${app.paginacion.tamano-maximo:100}") int tamanoMaximo) {
        this.repository = repository;
        this.notificaciones = notificaciones;
        this.tamanoMaximo = tamanoMaximo;
    }

    public PageResponse<transaccion> consultar(int page, int size) {
        if (page < 0) {
            throw new BadRequestException("El parametro 'page' debe ser mayor o igual a 0");
        }
        if (size < 1 || size > tamanoMaximo) {
            throw new BadRequestException("El parametro 'size' debe estar entre 1 y " + tamanoMaximo);
        }
        long total = repository.count();
        List<transaccion> contenido = repository.findAll(page, size);
        log.info("Consulta de transacciones: page={}, size={}, devueltas={}, total={}",
                page, size, contenido.size(), total);
        return PageResponse.of(contenido, page, size, total);
    }

    public transaccion consultarPorId(int id) {
        validarId(id);
        return repository.findById(id)
                .orElseThrow(() -> {
                    log.warn("Transaccion id={} no encontrada", id);
                    return new ResourceNotFoundException("No existe la transaccion con id " + id);
                });
    }

    public Resumen resumen() {
        return repository.resumen();
    }

    /** Totales de las transacciones confirmadas del mes indicado. */
    public Resumen resumen(YearMonth mes) {
        return repository.resumen(mes.atDay(1), mes.plusMonths(1).atDay(1));
    }

    /** Las {@code cantidad} transacciones mas recientes. */
    public List<transaccion> ultimas(int cantidad) {
        return consultar(0, cantidad).content();
    }

    public List<transaccion> buscar(String texto, int limite) {
        String t = vacioANull(texto);
        if (t == null || t.length() < 2) {
            throw new BadRequestException("Escribe al menos 2 caracteres para buscar");
        }
        return repository.buscar(t, limite);
    }

    public transaccion crear(TransaccionRequest request) {
        return crear(request, Origen.API);
    }

    public transaccion crear(TransaccionRequest request, Origen origen) {
        TransaccionRequest datos = validarYNormalizar(request);
        int id = repository.insert(datos);
        transaccion creada = consultarPorId(id);
        log.info("Transaccion id={} creada desde {}", id, origen.nombre());
        notificaciones.notificar("creada", creada, origen);
        return creada;
    }

    public transaccion actualizar(int id, TransaccionRequest request) {
        return actualizar(id, request, Origen.API);
    }

    public transaccion actualizar(int id, TransaccionRequest request, Origen origen) {
        validarId(id);
        TransaccionRequest datos = validarYNormalizar(request);
        if (repository.update(id, datos) == 0) {
            log.warn("Intento de actualizar transaccion inexistente id={}", id);
            throw new ResourceNotFoundException("No existe la transaccion con id " + id);
        }
        transaccion actualizada = consultarPorId(id);
        log.info("Transaccion id={} actualizada desde {}", id, origen.nombre());
        notificaciones.notificar("actualizada", actualizada, origen);
        return actualizada;
    }

    /**
     * Pasa la transaccion a estado 'anulada'. Es la alternativa a eliminar cuando
     * la transaccion esta ligada a pagos, facturas o compras.
     */
    public transaccion anular(int id, Origen origen) {
        transaccion existente = consultarPorId(id);
        if ("anulada".equals(existente.getEstado())) {
            throw new BadRequestException("La transaccion " + id + " ya esta anulada");
        }
        if (repository.actualizarEstado(id, "anulada") == 0) {
            throw new ResourceNotFoundException("No existe la transaccion con id " + id);
        }
        transaccion anulada = consultarPorId(id);
        log.info("Transaccion id={} anulada desde {}", id, origen.nombre());
        notificaciones.notificar("anulada", anulada, origen);
        return anulada;
    }

    public void eliminar(int id) {
        eliminar(id, Origen.API);
    }

    public void eliminar(int id, Origen origen) {
        transaccion existente = consultarPorId(id);
        if (repository.deleteById(id) == 0) {
            // Otro cliente la elimino entre la consulta y el DELETE.
            log.warn("Intento de eliminar transaccion inexistente id={}", id);
            throw new ResourceNotFoundException("No existe la transaccion con id " + id);
        }
        log.info("Transaccion id={} eliminada desde {}", id, origen.nombre());
        notificaciones.notificar("eliminada", existente, origen);
    }

    private void validarId(int id) {
        if (id <= 0) {
            throw new BadRequestException("El id debe ser un entero positivo");
        }
    }

    /**
     * Valida el cuerpo y devuelve una copia normalizada: textos recortados y en minuscula
     * para los enums, vacios convertidos a null y estado por defecto 'confirmada'.
     */
    TransaccionRequest validarYNormalizar(TransaccionRequest r) {
        if (r == null) {
            throw new BadRequestException("El cuerpo de la peticion es obligatorio");
        }
        String tipo = enumValor("tipo", r.tipo(), TIPOS, true);
        if (r.monto() == null) {
            throw new BadRequestException("El campo 'monto' es obligatorio");
        }
        if (r.monto().signum() <= 0) {
            throw new BadRequestException("El campo 'monto' debe ser mayor que 0");
        }
        if (r.monto().scale() > 2) {
            throw new BadRequestException("El campo 'monto' admite maximo 2 decimales");
        }
        if (r.monto().compareTo(MONTO_MAXIMO) > 0) {
            throw new BadRequestException("El campo 'monto' supera el maximo permitido");
        }
        if (r.fecha() == null) {
            throw new BadRequestException("El campo 'fecha' es obligatorio (formato yyyy-MM-dd)");
        }
        String metodoPago = enumValor("metodoPago", r.metodoPago(), METODOS_PAGO, false);
        String estado = enumValor("estado", r.estado(), ESTADOS, false);
        String referencia = vacioANull(r.referencia());
        if (referencia != null && referencia.length() > REFERENCIA_MAX) {
            throw new BadRequestException("El campo 'referencia' admite maximo " + REFERENCIA_MAX + " caracteres");
        }
        idOpcional("categoriaId", r.categoriaId());
        idOpcional("createdBy", r.createdBy());
        idOpcional("idSocio", r.idSocio());

        return new TransaccionRequest(tipo, r.monto(), r.fecha(), vacioANull(r.descripcion()), metodoPago,
                r.categoriaId(), referencia, r.createdBy(), r.idSocio(), estado != null ? estado : "confirmada");
    }

    private static String enumValor(String campo, String valor, Set<String> permitidos, boolean obligatorio) {
        String v = vacioANull(valor);
        if (v == null) {
            if (obligatorio) {
                throw new BadRequestException("El campo '" + campo + "' es obligatorio");
            }
            return null;
        }
        v = v.toLowerCase();
        if (!permitidos.contains(v)) {
            throw new BadRequestException("El campo '" + campo + "' debe ser uno de: "
                    + String.join(", ", permitidos.stream().sorted().toList()));
        }
        return v;
    }

    private static void idOpcional(String campo, Integer valor) {
        if (valor != null && valor <= 0) {
            throw new BadRequestException("El campo '" + campo + "' debe ser un entero positivo");
        }
    }

    private static String vacioANull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
