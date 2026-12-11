package com.example.cliente.controller.elastic;

import com.example.cliente.entity.TipoCliente;
import com.example.cliente.entity.elastic.PedidoDocumental;
import com.example.cliente.service.elastic.PedidoService;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/pedidos")
public class PedidoController {

    private final PedidoService pedidoService;

    public PedidoController(PedidoService pedidoService) {
        this.pedidoService = pedidoService;
    }

    @PostMapping("/sincronizar")
    public Map<String, Long> sincronizar() {
        return Map.of("documentosEnIndice", pedidoService.sincronizarTodos());
    }

    @GetMapping("/cliente/{clienteId}")
    public List<PedidoDocumental> porCliente(@PathVariable String clienteId) {
        return pedidoService.buscarPorCliente(clienteId);
    }

    @GetMapping("/filtrar")
    public List<PedidoDocumental> filtrar(@RequestParam TipoCliente tipo,
                                          @RequestParam(defaultValue = "0") Double totalMin) {
        return pedidoService.filtrarPorTipoYTotal(tipo, totalMin);
    }

    @GetMapping("/buscar")
    public List<PedidoDocumental> buscar(@RequestParam String texto) {
        return pedidoService.buscarPorTexto(texto);
    }
}