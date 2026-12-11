package com.example.cliente.controller.websocket;

import com.example.cliente.service.websocket.WebSocketPuroService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

/** Puerta de entrada de las conexiones WebSocket puras (ruta /ws/puro, ver WebSocketPuroConfig).
 * Hace el papel de un controller: recibe lo que llega de fuera y delega en el servicio.
 * Solo gestiona el CICLO DE VIDA de la conexion: abrir -> (mensajes) -> cerrar / error.
 */
@Component
public class NotificacionesWebSocketHandler extends TextWebSocketHandler {

    private static final Logger log = LoggerFactory.getLogger(NotificacionesWebSocketHandler.class);

    private final WebSocketPuroService webSocketPuroService;

    public NotificacionesWebSocketHandler(WebSocketPuroService webSocketPuroService) {
        this.webSocketPuroService = webSocketPuroService;
    }

    // 1. handshake HTTP terminado (101 Switching Protocols): la conexion ya esta abierta
    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        webSocketPuroService.registrar(session);
    }

    /* 2. handleTextMessage (mensajes del navegador) NO se sobrescribe: el canal es solo
     *    servidor -> navegador, y TextWebSocketHandler ya ignora lo que llegue. */

    // 3a. error de red (pestaña matada, wifi caido...): se quita la sesion
    @Override
    public void handleTransportError(WebSocketSession session, Throwable exception) {
        log.warn("[WS puro] error de transporte en {}: {}", session.getId(), exception.getMessage());
        webSocketPuroService.eliminar(session.getId());
    }

    // 3b. cierre normal o anormal: siempre se quita la sesion para no enviar a un socket muerto
    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) {
        webSocketPuroService.eliminar(session.getId());
    }
}
