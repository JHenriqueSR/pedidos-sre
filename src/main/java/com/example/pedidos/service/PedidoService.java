package com.example.pedidos.service;

import com.example.pedidos.dto.PedidoRequest;
import com.example.pedidos.exception.PedidoNaoEncontradoException;
import com.example.pedidos.model.ItemPedido;
import com.example.pedidos.model.Pedido;
import com.example.pedidos.repository.PedidoRepository;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Regras de negocio + instrumentacao (Micrometer).
 *
 * Metricas customizadas (nomes como aparecem em /actuator/prometheus):
 *  - pedidos_criados_total          (Counter)  pedidos criados com sucesso
 *  - pedidos_cancelados_total       (Counter)  pedidos cancelados
 *  - pedidos_erro_total             (Counter)  falhas de processamento (HTTP 500)
 *  - pedidos_latencia_seconds_*     (Timer + histograma) latencia por operacao
 *  - pedidos_em_andamento           (Gauge)    requisicoes de criacao sendo processadas agora
 *  - pedidos_abertos                (Gauge)    pedidos com status CRIADO armazenados
 */
@Service
public class PedidoService {

    private final PedidoRepository repository;
    private final MeterRegistry registry;

    private final Counter pedidosCriados;
    private final Counter pedidosCancelados;
    private final Counter pedidosErro;
    private final AtomicInteger emAndamento = new AtomicInteger(0);

    public PedidoService(PedidoRepository repository, MeterRegistry registry) {
        this.repository = repository;
        this.registry = registry;

        this.pedidosCriados = Counter.builder("pedidos.criados")
                .description("Total de pedidos criados com sucesso")
                .register(registry);
        this.pedidosCancelados = Counter.builder("pedidos.cancelados")
                .description("Total de pedidos cancelados")
                .register(registry);
        this.pedidosErro = Counter.builder("pedidos.erro")
                .description("Total de falhas de processamento ao criar pedidos (HTTP 500)")
                .register(registry);

        Gauge.builder("pedidos.em_andamento", emAndamento, AtomicInteger::get)
                .description("Criacoes de pedido em processamento neste instante")
                .register(registry);
        Gauge.builder("pedidos.abertos", repository, r -> r.countByStatus(Pedido.STATUS_CRIADO))
                .description("Pedidos com status CRIADO armazenados")
                .register(registry);
    }

    /** Timer com histograma (permite calcular p95) e buckets nos limites do SLO (300 ms). */
    private Timer timer(String operacao) {
        return Timer.builder("pedidos.latencia")
                .description("Latencia das operacoes de pedido")
                .tag("operacao", operacao)
                .publishPercentileHistogram()
                .serviceLevelObjectives(Duration.ofMillis(100), Duration.ofMillis(300), Duration.ofMillis(500))
                .register(registry);
    }

    public Pedido criar(PedidoRequest request, boolean simularFalha, long atrasoMs) {
        Timer.Sample sample = Timer.start(registry);
        emAndamento.incrementAndGet();
        try {
            if (atrasoMs > 0) {
                dormir(atrasoMs);
            }
            if (simularFalha) {
                throw new IllegalStateException("Falha simulada no processamento do pedido");
            }

            Pedido pedido = new Pedido();
            pedido.setCliente(request.cliente());
            BigDecimal total = BigDecimal.ZERO;
            for (PedidoRequest.ItemRequest item : request.itens()) {
                pedido.getItens().add(new ItemPedido(item.produto(), item.quantidade(), item.precoUnitario()));
                total = total.add(item.precoUnitario().multiply(BigDecimal.valueOf(item.quantidade())));
            }
            pedido.setTotal(total);
            pedido.setStatus(Pedido.STATUS_CRIADO);
            pedido.setCriadoEm(Instant.now());

            Pedido salvo = repository.save(pedido);
            pedidosCriados.increment();
            return salvo;
        } catch (RuntimeException e) {
            pedidosErro.increment();
            throw e;
        } finally {
            emAndamento.decrementAndGet();
            sample.stop(timer("criar"));
        }
    }

    public List<Pedido> listar() {
        Timer.Sample sample = Timer.start(registry);
        try {
            return repository.findAll();
        } finally {
            sample.stop(timer("listar"));
        }
    }

    public Pedido buscar(Long id) {
        Timer.Sample sample = Timer.start(registry);
        try {
            return repository.findById(id).orElseThrow(() -> new PedidoNaoEncontradoException(id));
        } finally {
            sample.stop(timer("buscar"));
        }
    }

    public Pedido cancelar(Long id) {
        Timer.Sample sample = Timer.start(registry);
        try {
            Pedido pedido = repository.findById(id).orElseThrow(() -> new PedidoNaoEncontradoException(id));
            if (!Pedido.STATUS_CANCELADO.equals(pedido.getStatus())) {
                pedido.setStatus(Pedido.STATUS_CANCELADO);
                pedido = repository.save(pedido);
                pedidosCancelados.increment();
            }
            return pedido;
        } finally {
            sample.stop(timer("cancelar"));
        }
    }

    private void dormir(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
