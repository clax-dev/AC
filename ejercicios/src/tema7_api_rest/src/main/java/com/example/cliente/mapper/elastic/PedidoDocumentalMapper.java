package com.example.cliente.mapper.elastic;

import com.example.cliente.entity.TipoCliente;
import com.example.cliente.entity.elastic.PedidoDocumental;
import com.example.cliente.entity.sql.Cliente;
import com.example.cliente.entity.sql.Pedido;
import com.example.cliente.repositories.sql.EmpresaRepository;
import com.example.cliente.repositories.sql.PersonaRepository;
import org.springframework.stereotype.Component;

@Component
public class PedidoDocumentalMapper {

    private final PersonaRepository personaRepository;
    private final EmpresaRepository empresaRepository;

    public PedidoDocumentalMapper(PersonaRepository personaRepository, EmpresaRepository empresaRepository) {
        this.personaRepository = personaRepository;
        this.empresaRepository = empresaRepository;
    }

    public PedidoDocumental toDocumento(Pedido pedido) {
        Cliente cliente = pedido.getCliente();

        String nombreCliente = null;
        String sector = null;   // las personas no tienen sector: se queda null

        if (cliente.getTipo() == TipoCliente.EMPRESA) {
            var empresa = empresaRepository.findByClienteId(cliente.getId()).orElse(null);
            if (empresa != null) {
                nombreCliente = empresa.getRazonSocial();
                sector = empresa.getSector();
            }
        } else {
            var persona = personaRepository.findByClienteId(cliente.getId()).orElse(null);
            if (persona != null) {
                nombreCliente = persona.getNombre() + " " + persona.getApellidos();
            }
        }

        return new PedidoDocumental(
                String.valueOf(pedido.getId()),     // mismo id que en PostgreSQL
                pedido.getFecha(),
                pedido.getTotal().doubleValue(),    // BigDecimal → Double
                String.valueOf(cliente.getId()),
                cliente.getTipo(),
                nombreCliente,
                sector);
    }
}