<#
.SYNOPSIS
  Teste de carga da API de Pedidos (PowerShell puro, sem WSL / Git Bash / .sh).

.DESCRIPTION
  Gera trafego em 4 fases e, no final, imprime uma tabela-resumo (prints para o relatorio):
    1) Trafego normal  - criacao de pedidos + consultas
    2) Cancelamentos   - cancela pedidos existentes (e consulta ids inexistentes -> 404)
    3) Fase de ERROS   - 25% das criacoes falham (simularFalha=true) -> consome o error budget e dispara o alerta
    4) Fase LENTA      - criacoes com 600 ms de atraso artificial -> estoura o SLO de latencia (p95 < 300 ms)

.EXAMPLE
  .\scripts\load-test.ps1
  .\scripts\load-test.ps1 -FaseErroSegundos 240
#>
param(
    [string]$BaseUrl = "http://localhost:8080",
    [int]$Normais = 150,
    [int]$Cancelamentos = 40,
    [int]$FaseErroSegundos = 180,
    [int]$RequisicoesLentas = 25
)

$resultados = New-Object System.Collections.Generic.List[object]

function Enviar-Pedido {
    param([string]$Fase, [bool]$Falha = $false, [int]$Atraso = 0)

    $corpo = @{
        cliente = "Cliente " + (Get-Random -Minimum 1 -Maximum 50)
        itens   = @(
            @{ produto = "Caneta";  quantidade = (Get-Random -Minimum 1 -Maximum 5); precoUnitario = 3.50 },
            @{ produto = "Caderno"; quantidade = (Get-Random -Minimum 1 -Maximum 3); precoUnitario = 18.90 }
        )
    } | ConvertTo-Json -Depth 5 -Compress

    $url = "$BaseUrl/api/pedidos?simularFalha=$($Falha.ToString().ToLower())&atrasoMs=$Atraso"
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $ok = $true
    try {
        Invoke-RestMethod -Uri $url -Method Post -Body $corpo -ContentType "application/json" | Out-Null
    } catch {
        $ok = $false
    }
    $sw.Stop()
    $resultados.Add([pscustomobject]@{ Fase = $Fase; Ok = $ok; Ms = $sw.Elapsed.TotalMilliseconds })
}

function Calcular-P95 {
    param($valores)
    $v = @($valores | Sort-Object)
    if ($v.Count -eq 0) { return 0 }
    $i = [math]::Ceiling(0.95 * $v.Count) - 1
    return [math]::Round($v[$i], 1)
}

# --- 0) A aplicacao esta no ar? -------------------------------------------------
try {
    $saude = Invoke-RestMethod -Uri "$BaseUrl/actuator/health" -TimeoutSec 5
    Write-Host "Aplicacao no ar. Status: $($saude.status)" -ForegroundColor Green
} catch {
    Write-Host "ERRO: a aplicacao nao respondeu em $BaseUrl. Rode 'mvn spring-boot:run' em outro PowerShell e tente de novo." -ForegroundColor Red
    exit 1
}

$inicio = Get-Date
Write-Host "Inicio do teste de carga: $($inicio.ToString('HH:mm:ss'))" -ForegroundColor Cyan

# --- 1) Trafego normal ------------------------------------------------------------
$f1 = "1-normal"
Write-Host "`n[Fase 1] Trafego normal: $Normais criacoes de pedido..." -ForegroundColor Yellow
for ($i = 1; $i -le $Normais; $i++) {
    Enviar-Pedido -Fase $f1
    if ($i % 5 -eq 0) {
        try { Invoke-RestMethod -Uri "$BaseUrl/api/pedidos" -Method Get | Out-Null } catch { }
    }
    Start-Sleep -Milliseconds 100
}

# --- 2) Cancelamentos e consultas inexistentes (404 nao conta como erro de servidor) ---
$f2 = "2-cancelamentos"
Write-Host "`n[Fase 2] Cancelando $Cancelamentos pedidos..." -ForegroundColor Yellow
for ($i = 1; $i -le $Cancelamentos; $i++) {
    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $ok = $true
    try { Invoke-RestMethod -Uri "$BaseUrl/api/pedidos/$i/cancelar" -Method Put | Out-Null } catch { $ok = $false }
    $sw.Stop()
    $resultados.Add([pscustomobject]@{ Fase = $f2; Ok = $ok; Ms = $sw.Elapsed.TotalMilliseconds })
    Start-Sleep -Milliseconds 100
}
for ($i = 9001; $i -le 9005; $i++) {
    try { Invoke-RestMethod -Uri "$BaseUrl/api/pedidos/$i" -Method Get | Out-Null } catch { }
}

# --- 3) Fase de erros (25% das criacoes falham) ---------------------------------------
$f3 = "3-erros(25%)"
Write-Host "`n[Fase 3] Gerando ERROS por $FaseErroSegundos segundos (1 em cada 4 criacoes falha)." -ForegroundColor Yellow
Write-Host "         O alerta deve ficar PENDING e depois FIRING no Grafana (Alerting > Alert rules)." -ForegroundColor Yellow
$relogio = [System.Diagnostics.Stopwatch]::StartNew()
$n = 0
while ($relogio.Elapsed.TotalSeconds -lt $FaseErroSegundos) {
    $n++
    $falha = ($n % 4 -eq 0)
    Enviar-Pedido -Fase $f3 -Falha $falha
    if ($n % 50 -eq 0) {
        Write-Host ("         ... {0} requisicoes, {1:N0}s de {2}s" -f $n, $relogio.Elapsed.TotalSeconds, $FaseErroSegundos)
    }
    Start-Sleep -Milliseconds 400
}

# --- 4) Fase lenta (estoura o SLO de latencia) ------------------------------------
$f4 = "4-lenta(600ms)"
Write-Host "`n[Fase 4] $RequisicoesLentas criacoes lentas (600 ms de atraso artificial)..." -ForegroundColor Yellow
for ($i = 1; $i -le $RequisicoesLentas; $i++) {
    Enviar-Pedido -Fase $f4 -Atraso 600
    Start-Sleep -Milliseconds 100
}

# --- Resumo ---------------------------------------------------------------------------
$fim = Get-Date
Write-Host "`n================= RESULTADO DO TESTE DE CARGA =================" -ForegroundColor Cyan
Write-Host "Inicio: $($inicio.ToString('HH:mm:ss'))   Fim: $($fim.ToString('HH:mm:ss'))   Duracao: $([math]::Round(($fim - $inicio).TotalSeconds)) s"

$resultados | Group-Object Fase | ForEach-Object {
    $ms = @($_.Group | ForEach-Object { $_.Ms })
    $sucessos = @($_.Group | Where-Object { $_.Ok }).Count
    [pscustomobject]@{
        Fase          = $_.Name
        Requisicoes   = $_.Count
        Sucessos      = $sucessos
        Falhas        = $_.Count - $sucessos
        "Media (ms)"  = [math]::Round(($ms | Measure-Object -Average).Average, 1)
        "P95 (ms)"    = Calcular-P95 $ms
    }
} | Format-Table -AutoSize

$todas = @($resultados | ForEach-Object { $_.Ms })
$totalOk = @($resultados | Where-Object { $_.Ok }).Count
Write-Host ("TOTAL: {0} requisicoes | {1} com sucesso | {2} falhas | P95 geral (cliente): {3} ms" -f $resultados.Count, $totalOk, ($resultados.Count - $totalOk), (Calcular-P95 $todas))
Write-Host "`nAGORA (rapido, o alerta some ~1 minuto depois do fim da carga):" -ForegroundColor Green
Write-Host "  1) Grafana > Alerting > Alert rules  -> print do alerta em FIRING" -ForegroundColor Green
Write-Host "  2) Grafana > Dashboards > Pedidos API -> prints dos dois dashboards" -ForegroundColor Green
Write-Host "Carga concluida." -ForegroundColor Cyan
