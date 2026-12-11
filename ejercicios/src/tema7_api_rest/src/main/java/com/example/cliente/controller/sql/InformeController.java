package com.example.cliente.controller.sql;

import com.example.cliente.service.sql.InformeService;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.Map;

@RestController
@RequestMapping("/api/informes")
public class InformeController {

    private final InformeService informeService;

    public InformeController(InformeService informeService) {
        this.informeService = informeService;
    }

    // PRODUCTOR: Pide el informe y devuelve el ID al instante (HTTP 202 Accepted)
    @PostMapping
    public ResponseEntity<Map<String, String>> pedirInforme(
            @RequestParam(defaultValue = "TODOS") String tipoCliente) {

        String id = informeService.solicitarInforme(tipoCliente);
        return ResponseEntity.accepted().body(Map.of(
                "informeId", id,
                "estado", "EN_COLA",
                "suscripcionUrl", "/api/informes/" + id + "/notificaciones"
        ));
    }

    // NOTIFICACIÓN PUSH (SSE): El cliente espera aquí sin hacer polling
    @GetMapping(value = "/{id}/notificaciones", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter escucharNotificacion(@PathVariable String id) {
        return informeService.suscribirNotificacion(id);
    }

    // CONSULTA MANUAL (Por si quieren comprobar el estado en cualquier momento)
    @GetMapping("/{id}")
    public ResponseEntity<String> verEstado(@PathVariable String id) {
        return ResponseEntity.ok(informeService.consultarEstado(id));
    }

    // MONITOR EN VIVO: Muestra el estado de la cola y los trabajadores
    @GetMapping("/metricas")
    public ResponseEntity<String> verMetricasCola() {
        return ResponseEntity.ok(informeService.obtenerEstadoVisualCola());
    }

}

