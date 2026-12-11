package com.example.cliente.repositories.sql;

import com.example.cliente.entity.sql.Persona;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

// guarda y consulta personas; save() lo da JpaRepository
public interface PersonaRepository extends JpaRepository<Persona, Long> {
    // busca la persona asociada a un cliente (persona.cliente_id)
    Optional<Persona> findByClienteId(Long clienteId);
}
