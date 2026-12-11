package com.example.cliente.service.elastic;

import com.example.cliente.entity.TipoCliente;
import com.example.cliente.entity.elastic.PedidoDocumental;
import com.example.cliente.entity.sql.Pedido;
import com.example.cliente.mapper.elastic.PedidoDocumentalMapper;
import com.example.cliente.repositories.elastic.DocumentalPedidoRepository;
import com.example.cliente.repositories.sql.PedidoRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class PedidoService {

    private static final Logger log = LoggerFactory.getLogger(PedidoService.class);

    private final DocumentalPedidoRepository documentalPedidoRepository;
    private final PedidoRepository pedidoRepository;
    private final PedidoDocumentalMapper pedidoDocumentalMapper;

    public PedidoService(DocumentalPedidoRepository documentalPedidoRepository,
                         PedidoRepository pedidoRepository,
                         PedidoDocumentalMapper pedidoDocumentalMapper) {
        this.documentalPedidoRepository = documentalPedidoRepository;
        this.pedidoRepository = pedidoRepository;
        this.pedidoDocumentalMapper = pedidoDocumentalMapper;
    }

    public void indexar(Pedido pedido) {
        try {
            documentalPedidoRepository.save(pedidoDocumentalMapper.toDocumento(pedido));
        } catch (RuntimeException e) {
            log.error("No se pudo indexar el pedido {} en Elasticsearch: {}", pedido.getId(), e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public long sincronizarTodos() {
        List<PedidoDocumental> documentos = pedidoRepository.findAllConCliente().stream()
                .map(pedidoDocumentalMapper::toDocumento)
                .toList();
        documentalPedidoRepository.saveAll(documentos);
        return documentalPedidoRepository.count();
    }

    public List<PedidoDocumental> buscarPorCliente(String clienteId) {
        return documentalPedidoRepository.findByClienteId(clienteId);
    }

    public List<PedidoDocumental> filtrarPorTipoYTotal(TipoCliente tipo, Double totalMin) {
        return documentalPedidoRepository.findByTipoClienteAndTotalGreaterThanEqual(tipo, totalMin);
    }

    public List<PedidoDocumental> buscarPorTexto(String texto) {
        return documentalPedidoRepository.buscarPorTexto(texto);
    }
}