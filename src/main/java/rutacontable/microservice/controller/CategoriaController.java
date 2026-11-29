package rutacontable.microservice.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import rutacontable.microservice.repository.CategoriaRepository;

import java.util.List;

/**
 * Categorias activas de Ruta contable (solo lectura), para el selector del formulario web.
 */
@RestController
@RequestMapping("/api/categorias")
public class CategoriaController {

    /** @param tipo 'ingreso' o 'gasto', el mismo vocabulario que las transacciones */
    public record CategoriaDto(int id, String nombre, String tipo) {
    }

    private final CategoriaRepository categorias;

    public CategoriaController(CategoriaRepository categorias) {
        this.categorias = categorias;
    }

    @GetMapping
    public List<CategoriaDto> listar() {
        return categorias.listarActivas().stream()
                .map(c -> new CategoriaDto(c.id(), c.nombre(), c.aplicaA("ingreso") ? "ingreso" : "gasto"))
                .toList();
    }
}
