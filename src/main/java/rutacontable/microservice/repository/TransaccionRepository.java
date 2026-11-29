package rutacontable.microservice.repository;

import rutacontable.microservice.dto.Resumen;
import rutacontable.microservice.dto.TransaccionRequest;
import rutacontable.microservice.exception.BadRequestException;
import rutacontable.microservice.exception.ConflictException;
import rutacontable.microservice.exception.DataAccessLayerException;
import rutacontable.microservice.model.transaccion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

/**
 * Acceso a datos de transacciones mediante JDBC (JdbcTemplate) sobre PostgreSQL (Supabase).
 */
@Repository
public class TransaccionRepository {

    private static final Logger log = LoggerFactory.getLogger(TransaccionRepository.class);

    /** Columnas editables, en el mismo orden que {@link #valores(TransaccionRequest)}. */
    private static final String[] EDITABLES = {
            "tipo", "monto", "fecha", "descripcion", "metodo_pago", "categoria_id",
            "referencia", "created_by", "id_socio", "estado"};

    private static final String COLUMNAS =
            "id, tipo, monto, fecha, descripcion, created_at, metodo_pago, categoria_id, " +
            "referencia, created_by, id_socio, estado";

    private static final String MSG_REFERENCIA_INVALIDA =
            "La categoria, el usuario (createdBy) o el socio indicado no existe";

    private final JdbcTemplate jdbcTemplate;
    private final String tabla;

    private static final RowMapper<transaccion> ROW_MAPPER = (rs, rowNum) -> {
        transaccion t = new transaccion();
        t.setId(rs.getObject("id", Integer.class));
        t.setTipo(rs.getString("tipo"));
        t.setMonto(rs.getBigDecimal("monto"));
        Date fecha = rs.getDate("fecha");
        t.setFecha(fecha != null ? fecha.toLocalDate() : null);
        t.setDescripcion(rs.getString("descripcion"));
        Timestamp created = rs.getTimestamp("created_at");
        t.setCreatedAt(created != null ? created.toLocalDateTime() : null);
        t.setMetodoPago(rs.getString("metodo_pago"));
        t.setCategoriaId(rs.getObject("categoria_id", Integer.class));
        t.setReferencia(rs.getString("referencia"));
        t.setCreatedBy(rs.getObject("created_by", Integer.class));
        t.setIdSocio(rs.getObject("id_socio", Integer.class));
        t.setEstado(rs.getString("estado"));
        return t;
    };

    public TransaccionRepository(JdbcTemplate jdbcTemplate,
                                 @Value("${app.tabla.transacciones:transacciones}") String tabla) {
        // El nombre de tabla proviene de configuracion; se valida para evitar inyeccion SQL.
        if (!tabla.matches("[A-Za-z0-9_]+")) {
            throw new IllegalArgumentException("Nombre de tabla invalido: " + tabla);
        }
        this.jdbcTemplate = jdbcTemplate;
        this.tabla = tabla;
        log.info("TransaccionRepository inicializado sobre la tabla '{}'", tabla);
    }

    /**
     * Consulta paginada ordenada por fecha e id descendente.
     */
    public List<transaccion> findAll(int page, int size) {
        String sql = "SELECT " + COLUMNAS + " FROM " + tabla +
                " ORDER BY fecha DESC, id DESC LIMIT ? OFFSET ?";
        long offset = (long) page * size;
        try {
            log.debug("Ejecutando consulta paginada: page={}, size={}, offset={}", page, size, offset);
            return jdbcTemplate.query(sql, ROW_MAPPER, size, offset);
        } catch (DataAccessException ex) {
            log.error("Error consultando transacciones (page={}, size={}): {}", page, size, ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al consultar las transacciones", ex);
        }
    }

    public long count() {
        String sql = "SELECT COUNT(*) FROM " + tabla;
        try {
            Long total = jdbcTemplate.queryForObject(sql, Long.class);
            return total != null ? total : 0L;
        } catch (DataAccessException ex) {
            log.error("Error contando transacciones: {}", ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al contar las transacciones", ex);
        }
    }

    public Optional<transaccion> findById(int id) {
        String sql = "SELECT " + COLUMNAS + " FROM " + tabla + " WHERE id = ?";
        try {
            List<transaccion> result = jdbcTemplate.query(sql, ROW_MAPPER, id);
            return result.stream().findFirst();
        } catch (DataAccessException ex) {
            log.error("Error consultando transaccion id={}: {}", id, ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al consultar la transaccion " + id, ex);
        }
    }

    /**
     * @return numero de filas eliminadas (0 si no existia).
     */
    public int deleteById(int id) {
        String sql = "DELETE FROM " + tabla + " WHERE id = ?";
        try {
            int filas = jdbcTemplate.update(sql, id);
            log.debug("DELETE id={} -> filas afectadas={}", id, filas);
            return filas;
        } catch (DataIntegrityViolationException ex) {
            // En Supabase, cartera, pago_mensual, factura, compra, etc. referencian transactions sin ON DELETE.
            log.warn("No se puede eliminar la transaccion id={}: tiene registros vinculados", id);
            throw new ConflictException("La transaccion " + id + " esta vinculada a otros registros " +
                    "(pago, factura, cartera o compra). Anulela en lugar de eliminarla.");
        } catch (DataAccessException ex) {
            log.error("Error eliminando transaccion id={}: {}", id, ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al eliminar la transaccion " + id, ex);
        }
    }

    /**
     * @return id generado para la nueva transaccion.
     */
    public int insert(TransaccionRequest t) {
        String sql = "INSERT INTO " + tabla + " (" + String.join(", ", EDITABLES) + ") VALUES (" +
                String.join(", ", Collections.nCopies(EDITABLES.length, "?")) + ")";
        Object[] valores = valores(t);
        KeyHolder keyHolder = new GeneratedKeyHolder();
        try {
            jdbcTemplate.update(con -> {
                // En PostgreSQL, RETURN_GENERATED_KEYS devuelve todas las columnas; se pide solo el id.
                PreparedStatement ps = con.prepareStatement(sql, new String[]{"id"});
                for (int i = 0; i < valores.length; i++) {
                    ps.setObject(i + 1, valores[i]);
                }
                return ps;
            }, keyHolder);
            Number key = keyHolder.getKey();
            if (key == null) {
                throw new DataAccessLayerException("La base de datos no devolvio el id generado", null);
            }
            log.debug("INSERT -> id generado={}", key);
            return key.intValue();
        } catch (DuplicateKeyException ex) {
            log.warn("Referencia duplicada al crear transaccion: {}", t.referencia());
            throw new ConflictException("Ya existe una transaccion con la referencia '" + t.referencia() + "'");
        } catch (DataIntegrityViolationException ex) {
            log.warn("Datos referenciados inexistentes al crear transaccion: {}", ex.getMessage());
            throw new BadRequestException(MSG_REFERENCIA_INVALIDA);
        } catch (DataAccessException ex) {
            log.error("Error creando transaccion: {}", ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al crear la transaccion", ex);
        }
    }

    /**
     * @return numero de filas actualizadas (0 si no existia).
     */
    public int update(int id, TransaccionRequest t) {
        String sql = "UPDATE " + tabla + " SET " + String.join(" = ?, ", EDITABLES) + " = ? WHERE id = ?";
        Object[] valores = valores(t);
        Object[] params = Arrays.copyOf(valores, valores.length + 1);
        params[valores.length] = id;
        try {
            int filas = jdbcTemplate.update(sql, params);
            log.debug("UPDATE id={} -> filas afectadas={}", id, filas);
            return filas;
        } catch (DuplicateKeyException ex) {
            log.warn("Referencia duplicada al actualizar transaccion id={}: {}", id, t.referencia());
            throw new ConflictException("Ya existe una transaccion con la referencia '" + t.referencia() + "'");
        } catch (DataIntegrityViolationException ex) {
            log.warn("Datos referenciados inexistentes al actualizar transaccion id={}: {}", id, ex.getMessage());
            throw new BadRequestException(MSG_REFERENCIA_INVALIDA);
        } catch (DataAccessException ex) {
            log.error("Error actualizando transaccion id={}: {}", id, ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al actualizar la transaccion " + id, ex);
        }
    }

    /**
     * Busca por texto en la descripcion o la referencia (sin distinguir mayusculas).
     */
    public List<transaccion> buscar(String texto, int limite) {
        String patron = "%" + texto.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        String sql = "SELECT " + COLUMNAS + " FROM " + tabla +
                " WHERE descripcion ILIKE ? OR referencia ILIKE ? ORDER BY fecha DESC, id DESC LIMIT ?";
        try {
            return jdbcTemplate.query(sql, ROW_MAPPER, patron, patron, limite);
        } catch (DataAccessException ex) {
            log.error("Error buscando transacciones: {}", ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al buscar las transacciones", ex);
        }
    }

    /**
     * Cambia solo el estado (por ejemplo, para anular).
     * @return numero de filas actualizadas (0 si no existia).
     */
    public int actualizarEstado(int id, String estado) {
        String sql = "UPDATE " + tabla + " SET estado = ? WHERE id = ?";
        try {
            return jdbcTemplate.update(sql, estado, id);
        } catch (DataAccessException ex) {
            log.error("Error cambiando estado de transaccion id={}: {}", id, ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al cambiar el estado de la transaccion " + id, ex);
        }
    }

    /**
     * Totales de las transacciones confirmadas.
     */
    public Resumen resumen() {
        return resumen(null, null);
    }

    /**
     * Totales de las transacciones confirmadas con fecha en [desde, hasta). Sin rango si ambos son null.
     */
    public Resumen resumen(LocalDate desde, LocalDate hasta) {
        String sql = "SELECT " +
                "COALESCE(SUM(CASE WHEN tipo = 'ingreso' THEN monto END), 0) AS ingresos, " +
                "COALESCE(SUM(CASE WHEN tipo = 'gasto' THEN monto END), 0) AS gastos, " +
                "COUNT(*) AS cantidad FROM " + tabla + " WHERE estado = ?" +
                (desde != null ? " AND fecha >= ? AND fecha < ?" : "");
        Object[] params = desde != null
                ? new Object[]{"confirmada", Date.valueOf(desde), Date.valueOf(hasta)}
                : new Object[]{"confirmada"};
        try {
            return jdbcTemplate.queryForObject(sql, (rs, rowNum) -> {
                BigDecimal ingresos = rs.getBigDecimal("ingresos");
                BigDecimal gastos = rs.getBigDecimal("gastos");
                return new Resumen(ingresos, gastos, ingresos.subtract(gastos), rs.getLong("cantidad"));
            }, params);
        } catch (DataAccessException ex) {
            log.error("Error calculando resumen: {}", ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al calcular el resumen", ex);
        }
    }

    private static Object[] valores(TransaccionRequest t) {
        return new Object[]{
                t.tipo(), t.monto(), t.fecha() != null ? Date.valueOf(t.fecha()) : null, t.descripcion(),
                t.metodoPago(), t.categoriaId(), t.referencia(), t.createdBy(), t.idSocio(), t.estado()};
    }
}
