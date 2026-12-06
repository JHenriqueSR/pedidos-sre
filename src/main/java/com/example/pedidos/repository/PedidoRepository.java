package com.example.pedidos.repository;

import com.example.pedidos.model.Pedido;
import org.springframework.data.jpa.repository.JpaRepository;

public interface PedidoRepository extends JpaRepository<Pedido, Long> {
    long countByStatus(String status);
}
