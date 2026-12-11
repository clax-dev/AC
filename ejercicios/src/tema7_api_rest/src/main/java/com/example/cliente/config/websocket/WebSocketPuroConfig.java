package com.example.cliente.config.websocket;

import com.example.cliente.controller.websocket.NotificacionesWebSocketHandler;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

/** Cableado de la version WebSocket PURO.
 * Une una URL con su handler: wss://localhost:8443/ws/puro -> NotificacionesWebSocketHandler.
 * No hay broker ni destinos: el handler y WebSocketPuroService lo gestionan todo a mano.
 */
@Configuration
@EnableWebSocket
public class WebSocketPuroConfig implements WebSocketConfigurer {

    public static final String RUTA = "/ws/puro";

    private final NotificacionesWebSocketHandler handler;

    public WebSocketPuroConfig(NotificacionesWebSocketHandler handler) {
        this.handler = handler;
    }

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // sin setAllowedOrigins: solo se aceptan handshakes desde el mismo origen (los dashboards de /dashboard)
        registry.addHandler(handler, RUTA);
    }
}
