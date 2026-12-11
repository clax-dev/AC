package com.example.cliente.config.websocket;

import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;

/** Cableado de la version STOMP.
 * - /ws/stomp: URL donde el navegador abre el WebSocket (el transporte).
 * - /topic: el broker simple en memoria reparte los mensajes que empiezan por /topic
 *           a los clientes suscritos a ese destino (/topic/pedidos, /topic/clientes).
 * - /app: prefijo para mensajes navegador -> servidor (@MessageMapping). No lo usamos,
 *         se deja declarado para separar "lo que va a un controlador" de "lo que va al broker".
 */
@Configuration
@EnableWebSocketMessageBroker
public class StompConfig implements WebSocketMessageBrokerConfigurer {

    public static final String RUTA = "/ws/stomp";

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        // sin SockJS: los navegadores actuales soportan WebSocket nativo
        registry.addEndpoint(RUTA);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        registry.enableSimpleBroker("/topic");
        registry.setApplicationDestinationPrefixes("/app");
    }
}
