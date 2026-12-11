package com.example.cliente.service.sql;

import com.example.cliente.dto.AdminResumeDTO;
import com.example.cliente.repositories.sql.ClienteRepository;
import com.example.cliente.repositories.sql.PedidoRepository;
import com.example.cliente.repositories.sql.PermisosClienteRepository;
import com.example.cliente.repositories.sql.UsuarioRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class AdminService {
    private final ClienteRepository clienteRepository;
    private final PedidoRepository pedidoRepository;
    private final UsuarioRepository usuarioRepository;
    private final PermisosClienteRepository permisosClienteRepository;

    public AdminService(ClienteRepository clienteRepository, PedidoRepository pedidoRepository, UsuarioRepository usuarioRepository, PermisosClienteRepository permisosClienteRepository) {
        this.clienteRepository = clienteRepository;
        this.pedidoRepository = pedidoRepository;
        this.usuarioRepository = usuarioRepository;
        this.permisosClienteRepository = permisosClienteRepository;
    }

    public AdminResumeDTO resumen() {
        return new AdminResumeDTO(
                clienteRepository.count(),
                pedidoRepository.count(),
                usuarioRepository.count(),
                permisosClienteRepository.count());
    }

}
