package com.example.cliente.service.websocket;

import com.example.cliente.dto.NotificacionDTO;
import com.example.cliente.dto.evento.ClienteEstadoCambiadoEvento;
import com.example.cliente.dto.evento.PedidoCreadoEvento;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Version WebSocket PURO: aqui lo hacemos todo a mano.
 * 1. Guarda las sesiones abiertas (el handler le avisa al abrir y al cerrar).
 * 2. Escucha los eventos de negocio que publica ClienteService.
 * 3. Convierte el evento a JSON y lo envia a TODAS las sesiones (broadcast).
 * No hay destinos ni suscripciones: todos reciben todo y el navegador filtra por "tipo".
 */
@Service
public class WebSocketPuroService {

    private static final Logger log = LoggerFactory.getLogger(WebSocketPuroService.class);

    // limites del decorador: si un navegador va lento, como mucho 5 s esperando o 64 KB en cola
    private static final int LIMITE_ENVIO_MS = 5_000;
    private static final int LIMITE_BUFFER_BYTES = 64 * 1024;

    /* clave = id de la sesion. ConcurrentHashMap porque lo usan varios hilos a la vez:
     *  - hilos del servidor WebSocket: registrar() y eliminar() al conectar/desconectar
     *  - hilos HTTP: el broadcast que nace de un POST/PATCH
     */
    private final Map<String, WebSocketSession> sesiones = new ConcurrentHashMap<>();
    private final JsonMapper jsonMapper;

    public WebSocketPuroService(JsonMapper jsonMapper) {
        this.jsonMapper = jsonMapper;
    }

    // ===== CICLO DE VIDA (lo llama NotificacionesWebSocketHandler) =====

    public void registrar(WebSocketSession sesion) {
        /* sendMessage() NO es thread-safe: si dos POST a la vez escriben en la misma sesion
         * se mezclan los frames. El decorador pone en cola los envios de cada sesion. */
        WebSocketSession segura = new ConcurrentWebSocketSessionDecorator(sesion, LIMITE_ENVIO_MS, LIMITE_BUFFER_BYTES);
        sesiones.put(sesion.getId(), segura);
        log.info("[WS puro] conectada {} -> {} sesiones abiertas", sesion.getId(), sesiones.size());
        // saludo solo al que llega, para que el dashboard muestre "conectado" con dato del servidor
        enviar(segura, NotificacionDTO.de(NotificacionDTO.Tipo.CONEXION, Map.of("sesiones", sesiones.size())));
    }

    public void eliminar(String idSesion) {
        if (sesiones.remove(idSesion) != null) {
            log.info("[WS puro] cerrada {} -> {} sesiones abiertas", idSesion, sesiones.size());
        }
    }

    public int sesionesAbiertas() {
        return sesiones.size();
    }

    // ===== EVENTOS DE NEGOCIO =====
    /* AFTER_COMMIT: solo se ejecuta si la transaccion de ClienteService se ha confirmado.
     * Si el INSERT hace rollback, no se avisa de un pedido que no existe. */

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alCrearPedido(PedidoCreadoEvento evento) {
        broadcast(NotificacionDTO.de(NotificacionDTO.Tipo.PEDIDO_CREADO, evento));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alCambiarEstadoCliente(ClienteEstadoCambiadoEvento evento) {
        broadcast(NotificacionDTO.de(NotificacionDTO.Tipo.CLIENTE_ESTADO, evento.cliente()));
    }

    // ===== ENVIO =====

    private void broadcast(NotificacionDTO notificacion) {
        // values() de ConcurrentHashMap se puede recorrer aunque otro hilo borre a la vez
        sesiones.values().forEach(sesion -> enviar(sesion, notificacion));
        log.info("[WS puro] {} enviado a {} sesiones", notificacion.tipo(), sesiones.size());
    }

    private void enviar(WebSocketSession sesion, NotificacionDTO notificacion) {
        try {
            if (sesion.isOpen()) {
                sesion.sendMessage(new TextMessage(jsonMapper.writeValueAsString(notificacion)));
            } else {
                eliminar(sesion.getId());
            }
        } catch (IOException | RuntimeException e) {
            /* un navegador cerrado a mitad del envio NO debe romper el POST ni al resto:
             * se quita esa sesion y se sigue con las demas */
            log.warn("[WS puro] fallo al enviar a {}: {} -> se elimina", sesion.getId(), e.getMessage());
            eliminar(sesion.getId());
        }
    }
}
