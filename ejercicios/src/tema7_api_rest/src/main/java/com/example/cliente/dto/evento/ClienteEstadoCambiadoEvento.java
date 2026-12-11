package com.example.cliente.dto.evento;

import com.example.cliente.dto.ClienteResponseDTO;

/** Hecho de negocio: un cliente ha pasado a activo o a inactivo.
 * Lo publica ClienteService y lo escuchan los servicios de websocket/.
 * @param cliente el cliente con su nuevo estado ya guardado
 */
public record ClienteEstadoCambiadoEvento(
        ClienteResponseDTO cliente
) { }
