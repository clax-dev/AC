package com.example.cliente.repositories.sql;

import com.example.cliente.entity.sql.Pedido;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import java.util.List;

public interface PedidoRepository extends JpaRepository<Pedido, Long> {
    List<Pedido> findByClienteId(long id);

    // cargamos los datos antes de que se cierre la sesión de Hibernate (evita LazyInitializationException)
    @Query("SELECT p FROM Pedido p JOIN FETCH p.cliente")
    List<Pedido> findAllConCliente();
}
