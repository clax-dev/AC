package com.example.cliente.repositories.sql;

import com.example.cliente.entity.sql.Empresa;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

// guarda y consulta empresas; save() lo da JpaRepository
public interface EmpresaRepository extends JpaRepository<Empresa, Integer> {
    // busca la empresa asociada a un cliente (empresa.cliente_id)
    Optional<Empresa> findByClienteId(Long clienteId);
}
