package rutacontable.microservice.repository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import rutacontable.microservice.exception.DataAccessLayerException;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Lectura de la tabla real {@code categories} de Ruta contable (solo lectura).
 * Su columna {@code type} usa 'income' / 'expense'.
 */
@Repository
public class CategoriaRepository {

    private static final Logger log = LoggerFactory.getLogger(CategoriaRepository.class);

    public record Categoria(int id, String nombre, String tipo) {

        /** @param tipoTransaccion 'ingreso' o 'gasto' */
        public boolean aplicaA(String tipoTransaccion) {
            return ("ingreso".equals(tipoTransaccion) && "income".equals(tipo))
                    || ("gasto".equals(tipoTransaccion) && "expense".equals(tipo));
        }
    }

    private final JdbcTemplate jdbcTemplate;

    public CategoriaRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public List<Categoria> listarActivas() {
        String sql = "SELECT id, name, type FROM categories WHERE active = true ORDER BY name";
        try {
            return jdbcTemplate.query(sql, (rs, n) ->
                    new Categoria(rs.getInt("id"), rs.getString("name"), rs.getString("type")));
        } catch (DataAccessException ex) {
            log.error("Error consultando categorias: {}", ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al consultar las categorias", ex);
        }
    }

    /** id -> nombre, incluidas las inactivas (para mostrar transacciones antiguas). */
    public Map<Integer, String> nombres() {
        String sql = "SELECT id, name FROM categories";
        try {
            return jdbcTemplate.query(sql, (rs, n) -> Map.entry(rs.getInt("id"), rs.getString("name")))
                    .stream().collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        } catch (DataAccessException ex) {
            log.error("Error consultando nombres de categorias: {}", ex.getMessage(), ex);
            throw new DataAccessLayerException("Error al consultar las categorias", ex);
        }
    }
}
