# Pedidos API — Observabilidade e SRE (Spring Boot + Prometheus + Grafana)

Trabalho prático da disciplina **Observabilidade, SRE e Engenharia de Confiabilidade de Sistemas**.

API REST de **Pedidos (Order Service)** em Java 21 / Spring Boot, instrumentada com **Micrometer**, monitorada por **Prometheus + Grafana** (Docker Compose), com **SLIs/SLOs**, **dashboards**, **alerta** e **script de carga em PowerShell**.

> **Ambiente: Windows 10/11 puro com PowerShell.** Nenhum uso de WSL, Git Bash ou scripts `.sh`.
> A aplicação roda no host Windows; apenas Prometheus e Grafana rodam no Docker Desktop.

## Arquitetura

```
 PowerShell (load-test.ps1)
        │  HTTP (POST/GET/PUT /api/pedidos)
        ▼
 ┌─────────────────────────┐  /actuator/prometheus   ┌──────────────┐   PromQL   ┌─────────────────────┐
 │ Pedidos API (Spring Boot)│ ◄────────────────────── │  Prometheus  │ ◄───────── │ Grafana             │
 │ Windows, porta 8080      │   scrape a cada 15 s    │  Docker :9090│            │ Docker :3000        │
 │ H2 em memória            │                         └──────────────┘            │ dashboards + alerta │
 └─────────────────────────┘                                                      └─────────────────────┘
```

Prometheus (dentro do container) acessa a aplicação (no Windows) por `host.docker.internal:8080`.

## Domínio e métricas customizadas

| Métrica (em `/actuator/prometheus`) | Tipo | O que mede |
|---|---|---|
| `pedidos_criados_total` | Counter | pedidos criados com sucesso |
| `pedidos_cancelados_total` | Counter | pedidos cancelados |
| `pedidos_erro_total` | Counter | falhas de processamento ao criar pedido (HTTP 500) |
| `pedidos_latencia_seconds_*` | Timer + histograma (`publishPercentileHistogram`) | latência por operação (`criar`, `listar`, `buscar`, `cancelar`) |
| `pedidos_em_andamento` | Gauge | criações em processamento neste instante |
| `pedidos_abertos` | Gauge | pedidos com status `CRIADO` armazenados |

Além disso, o Actuator expõe métricas de HTTP (`http_server_requests_*`) e da JVM (`jvm_*`, `process_cpu_usage`).

## SLIs e SLOs

| Golden Signal | SLI (como medimos) | SLO |
|---|---|---|
| Latência | p95 da criação de pedido (`histogram_quantile(0.95, …pedidos_latencia_seconds_bucket{operacao="criar"})`) | **p95 < 300 ms** |
| Erros | criações com falha ÷ tentativas de criação (`pedidos_erro_total`) | **taxa de erro < 1%** (disponibilidade das criações ≥ 99%) |
| Tráfego | pedidos criados por segundo | acompanhamento (sem meta) |
| Saturação | uso de heap da JVM e CPU do processo | acompanhamento (alerta futuro > 80%) |

**Error budget** = 100% − 99% = **1%** das criações podem falhar.
**Burn rate** = taxa de erro ÷ 1%. Burn rate 1 = gastando o orçamento exatamente no ritmo permitido; 5 = cinco vezes mais rápido.

## Como executar (PowerShell)

Pré-requisitos: JDK 21, Maven, Docker Desktop em execução.

**1. Subir a aplicação** (PowerShell nº 1, deixar aberto):

```powershell
cd <pasta-do-repositorio>
mvn spring-boot:run
```

Teste: `curl.exe http://localhost:8080/actuator/prometheus` (deve listar `pedidos_criados_total` etc.).

**2. Subir Prometheus + Grafana** (PowerShell nº 2):

```powershell
cd <pasta-do-repositorio>\observabilidade
docker compose up -d
docker ps
```

- Prometheus: http://localhost:9090 → *Status → Targets* → job `pedidos-api` deve estar **UP**
- Grafana: http://localhost:3000 (usuário `admin`, senha `admin`)

O Grafana já sobe **provisionado**: data source Prometheus, os dois dashboards (pasta *Pedidos API*) e a regra de alerta. Nada precisa ser configurado manualmente.

**3. Gerar carga** (PowerShell nº 3):

```powershell
cd <pasta-do-repositorio>
Set-ExecutionPolicy -Scope Process -ExecutionPolicy Bypass
.\scripts\load-test.ps1
```

O script executa 4 fases (tráfego normal, cancelamentos, fase de erros de 25%, fase lenta com 600 ms) e imprime uma tabela-resumo no final (~5 min).

**4. Observar**

- Dashboards: *Pedidos API - Golden Signals* e *Pedidos API - Error Budget e Burn Rate*
- Alerta: *Alerting → Alert rules* → "Alta taxa de erro na API de Pedidos (burn rate)" → estado **Firing** durante/logo após a fase de erros

**5. Limpar**

```powershell
cd <pasta-do-repositorio>\observabilidade
docker compose down -v
```
No PowerShell da aplicação: `Ctrl+C`.

## Endpoints

| Método | Rota | Descrição |
|---|---|---|
| POST | `/api/pedidos` | cria pedido e calcula o total. Parâmetros de teste: `?simularFalha=true` (força HTTP 500) e `?atrasoMs=600` (atraso artificial) |
| GET | `/api/pedidos` | lista pedidos |
| GET | `/api/pedidos/{id}` | busca um pedido (404 se não existir) |
| PUT | `/api/pedidos/{id}/cancelar` | cancela pedido |

Exemplo:

```powershell
$corpo = '{"cliente":"Maria","itens":[{"produto":"Caneta","quantidade":2,"precoUnitario":3.5}]}'
Invoke-RestMethod -Uri http://localhost:8080/api/pedidos -Method Post -Body $corpo -ContentType "application/json"
```

## Alerta

Regra no Grafana Alerting (`observabilidade/grafana/provisioning/alerting/alertas.yml`): dispara quando a **taxa de erro do último minuto > 5%** (burn rate > 5x) por **1 minuto** consecutivo. Avaliação a cada 30 s.

## Estrutura do repositório

```
├── README.md
├── pom.xml
├── src/                         código-fonte Spring Boot (controller, service, model, repository, dto, exception)
├── observabilidade/
│   ├── docker-compose.yml       Prometheus + Grafana
│   ├── prometheus.yml           scrape de host.docker.internal:8080/actuator/prometheus
│   └── grafana/
│       ├── provisioning/        data source, provedor de dashboards, regra de alerta
│       └── dashboards/          golden-signals.json, error-budget.json
├── scripts/
│   └── load-test.ps1            teste de carga em PowerShell
└── docs/
    └── relatorio-tecnico.pdf    relatório final com prints
```

## Referências

- Guia da disciplina `trabalho.exercicio.guia.windows` (arquitetura Spring Boot no host + Prometheus/Grafana no Compose + `/actuator/prometheus`), adaptado do domínio "gestão de tarefas" para "pedidos".
- Documentação oficial: Spring Boot Actuator, Micrometer, Prometheus, Grafana provisioning.
