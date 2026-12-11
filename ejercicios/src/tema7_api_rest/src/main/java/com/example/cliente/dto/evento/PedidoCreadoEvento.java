package com.example.cliente.dto.evento;

import com.example.cliente.dto.PedidoDTO;

/** Hecho de negocio: se ha guardado un pedido nuevo.
 * Lo publica ClienteService y lo escuchan los servicios de websocket/.
 * ClienteService NO sabe quien lo escucha (puede ser nadie).
 * @param pedido        el pedido ya guardado (con su id)
 * @param clienteCodigo codigo del cliente, para que el dashboard muestre algo legible
 */
public record PedidoCreadoEvento(
        PedidoDTO pedido,
        String clienteCodigo
) { }
