package com.example.cliente.service.websocket;

import com.example.cliente.dto.NotificacionDTO;
import com.example.cliente.dto.evento.ClienteEstadoCambiadoEvento;
import com.example.cliente.dto.evento.PedidoCreadoEvento;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.MessagingException;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Version STOMP: aqui NO guardamos sesiones.
 * Publicamos en un destino (/topic/...) y el broker de Spring reparte el mensaje
 * a quien este suscrito a ese destino. Este servicio no sabe cuantos clientes hay.
 */
@Service
public class StompService {

    private static final Logger log = LoggerFactory.getLogger(StompService.class);

    // destinos publicos: el dashboard se suscribe a ellos
    public static final String TOPIC_PEDIDOS = "/topic/pedidos";
    public static final String TOPIC_CLIENTES = "/topic/clientes";

    private final SimpMessagingTemplate messagingTemplate;

    public StompService(SimpMessagingTemplate messagingTemplate) {
        this.messagingTemplate = messagingTemplate;
    }

    // AFTER_COMMIT: igual que en WebSocketPuroService, solo se avisa de lo que ya esta guardado
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alCrearPedido(PedidoCreadoEvento evento) {
        publicar(TOPIC_PEDIDOS, NotificacionDTO.de(NotificacionDTO.Tipo.PEDIDO_CREADO, evento));
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void alCambiarEstadoCliente(ClienteEstadoCambiadoEvento evento) {
        publicar(TOPIC_CLIENTES, NotificacionDTO.de(NotificacionDTO.Tipo.CLIENTE_ESTADO, evento.cliente()));
    }

    private void publicar(String destino, NotificacionDTO notificacion) {
        try {
            // convertAndSend: pasa el record a JSON y lo deja en el broker para ese destino
            messagingTemplate.convertAndSend(destino, notificacion);
            log.info("[STOMP] {} publicado en {}", notificacion.tipo(), destino);
        } catch (MessagingException e) {
            // si el broker falla, el pedido ya esta guardado: se registra y el POST sigue siendo 200
            log.warn("[STOMP] no se pudo publicar en {}: {}", destino, e.getMessage());
        }
    }
}
