package com.example.cliente.dto;

import java.time.LocalDateTime;

/** Mensaje que viaja al navegador por WebSocket (puro y STOMP).
 * Es el mismo formato en los dos canales para que los dashboards lo lean igual.
 * @param tipo  que ha pasado (el dashboard decide como pintarlo segun el tipo)
 * @param datos el DTO afectado (PedidoDTO o ClienteResponseDTO), nunca la entidad
 * @param fecha momento en que el servidor envia la notificacion
 */
public record NotificacionDTO(
        Tipo tipo,
        Object datos,
        LocalDateTime fecha
) {
    public enum Tipo {
        CONEXION,          // solo WebSocket puro: confirma la conexion al recien llegado
        PEDIDO_CREADO,
        CLIENTE_ESTADO
    }

    // atajo para no repetir LocalDateTime.now() en cada servicio
    public static NotificacionDTO de(Tipo tipo, Object datos) {
        return new NotificacionDTO(tipo, datos, LocalDateTime.now());
    }
}
