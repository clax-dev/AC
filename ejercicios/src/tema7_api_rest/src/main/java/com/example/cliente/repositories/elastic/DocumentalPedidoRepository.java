package com.example.cliente.repositories.elastic;

import com.example.cliente.entity.TipoCliente;
import com.example.cliente.entity.elastic.PedidoDocumental;
import org.springframework.data.elasticsearch.annotations.Query;
import org.springframework.data.elasticsearch.repository.ElasticsearchRepository;

import java.util.List;

public interface DocumentalPedidoRepository extends ElasticsearchRepository<PedidoDocumental, String> {
    // pedidos de un cliente: filtro exacto sobre un campo keyword
    List<PedidoDocumental> findByClienteId(String clienteId);

    // tipo de cliente + importe mínimo: keyword exacto + rango numérico
    List<PedidoDocumental> findByTipoClienteAndTotalGreaterThanEqual(TipoCliente tipoCliente, Double totalMin);

    // texto libre en nombre o sector: busca palabras en los campos text
    @Query("{\"multi_match\": {\"query\": \"?0\", \"fields\": [\"nombreCliente\", \"sector\"]}}")
    List<PedidoDocumental> buscarPorTexto(String texto);
}