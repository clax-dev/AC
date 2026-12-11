package com.example.cliente.repositories.sql;

import com.example.cliente.entity.sql.Usuario;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface UsuarioRepository extends JpaRepository<Usuario, Long> {
    // busca un usuario por su login (puede no existir)
    Optional<Usuario> findByUsuarioLogin(String usuarioLogin);
}
