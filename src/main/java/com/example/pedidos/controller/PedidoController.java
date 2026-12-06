package com.example.pedidos.controller;

import com.example.pedidos.dto.PedidoRequest;
import com.example.pedidos.model.Pedido;
import com.example.pedidos.service.PedidoService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;

@RestController
@RequestMapping("/api/pedidos")
public class PedidoController {

    private static final long ATRASO_MAXIMO_MS = 5000;

    private final PedidoService service;

    public PedidoController(PedidoService service) {
        this.service = service;
    }

    /**
     * Cria um pedido.
     * Parametros opcionais usados SOMENTE nos testes de carga (engenharia do caos):
     *  - simularFalha=true : forca um erro 500
     *  - atrasoMs=NNN      : adiciona NNN ms de atraso artificial (limitado a 5000)
     */
    @PostMapping
    public ResponseEntity<Pedido> criar(@Valid @RequestBody PedidoRequest request,
                                        @RequestParam(defaultValue = "false") boolean simularFalha,
                                        @RequestParam(defaultValue = "0") long atrasoMs) {
        long atraso = Math.max(0, Math.min(atrasoMs, ATRASO_MAXIMO_MS));
        Pedido pedido = service.criar(request, simularFalha, atraso);
        return ResponseEntity.created(URI.create("/api/pedidos/" + pedido.getId())).body(pedido);
    }

    @GetMapping
    public List<Pedido> listar() {
        return service.listar();
    }

    @GetMapping("/{id}")
    public Pedido buscar(@PathVariable Long id) {
        return service.buscar(id);
    }

    @PutMapping("/{id}/cancelar")
    public Pedido cancelar(@PathVariable Long id) {
        return service.cancelar(id);
    }
}
