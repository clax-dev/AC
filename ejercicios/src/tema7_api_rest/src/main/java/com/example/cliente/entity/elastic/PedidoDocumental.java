package com.example.cliente.entity.elastic;

import com.example.cliente.entity.TipoCliente;
import org.springframework.data.annotation.Id;
import org.springframework.data.elasticsearch.annotations.*;

import java.time.LocalDate;

@Document(indexName = "pedidos")
public class PedidoDocumental {

    @Id
    private String id;

    @Field(type = FieldType.Date, format = DateFormat.date)
    private LocalDate fecha;

    @Field(type = FieldType.Scaled_Float, scalingFactor = 100)
    private Double total;

    @Field(type = FieldType.Keyword)
    private String clienteId;

    @Field(type = FieldType.Keyword)
    private TipoCliente tipoCliente;

    @MultiField(
            mainField = @Field(type = FieldType.Text),
            otherFields = @InnerField(suffix = "keyword", type = FieldType.Keyword))
    private String nombreCliente;

    @MultiField(
            mainField = @Field(type = FieldType.Text),
            otherFields = @InnerField(suffix = "keyword", type = FieldType.Keyword))
    private String sector;

    // vacío: lo usa Spring Data para reconstruir el objeto al leer de Elasticsearch
    protected PedidoDocumental() {}

    public PedidoDocumental(String id, LocalDate fecha, Double total, String clienteId,
                            TipoCliente tipoCliente, String nombreCliente, String sector) {
        this.id = id;
        this.fecha = fecha;
        this.total = total;
        this.clienteId = clienteId;
        this.tipoCliente = tipoCliente;
        this.nombreCliente = nombreCliente;
        this.sector = sector;
    }

    public String getId() { return id; }
    public LocalDate getFecha() { return fecha; }
    public Double getTotal() { return total; }
    public String getClienteId() { return clienteId; }
    public TipoCliente getTipoCliente() { return tipoCliente; }
    public String getNombreCliente() { return nombreCliente; }
    public String getSector() { return sector; }
}