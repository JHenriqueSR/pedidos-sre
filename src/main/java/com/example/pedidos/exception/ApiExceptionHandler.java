package com.example.pedidos.exception;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.Map;

/**
 * Traduz excecoes em codigos HTTP:
 *  - pedido inexistente  -> 404 (erro do cliente, NAO consome error budget)
 *  - falha de processamento -> 500 (erro do servidor, consome error budget)
 * Erros de validacao do corpo (JSON invalido) continuam sendo tratados pelo Spring (400).
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(PedidoNaoEncontradoException.class)
    public ResponseEntity<Map<String, String>> naoEncontrado(PedidoNaoEncontradoException e) {
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("erro", e.getMessage()));
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<Map<String, String>> falhaProcessamento(IllegalStateException e) {
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("erro", e.getMessage()));
    }
}
