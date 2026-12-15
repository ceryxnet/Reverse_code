[CmdletBinding()]
#param(
#    [Parameter(Mandatory = $true)]
#    [string]$SourceRepository,
#
#    [string]$AnalysisOutput = (Join-Path $PSScriptRoot "analysis-output"),
#    [string]$Neo4jPassword,
#    [string]$Neo4jVersion = "5.26.12"
#)
param(
    [Parameter(Mandatory = $false)]
    [string]$SourceRepository,

    [Parameter(Mandatory = $false)]
    [string]$AnalysisOutput,

    [string]$Neo4jPassword,
    [string]$Neo4jVersion = "5.26.12"
)

$DefaultSource = "C:\Basket\AZURE"
$Defaultdest = "C:\Basket\RM\OUT_DISCOVERY"

if ([string]::IsNullOrWhiteSpace($SourceRepository)) {
    $InputUtente = Read-Host "SourceRepository (press enter to use '$DefaultSource')"
    if ([string]::IsNullOrWhiteSpace($InputUtente)) {
        $SourceRepository = $DefaultSource
    } else {
        $SourceRepository = $InputUtente
    }
}

if ([string]::IsNullOrWhiteSpace($AnalysisOutput)) {
    $InputUtente = Read-Host "AnalysisOutput (press enter to use '$Defaultdest')"
    if ([string]::IsNullOrWhiteSpace($InputUtente)) {
        $AnalysisOutput = $Defaultdest
    } else {
        $AnalysisOutput = $InputUtente
    }
}

$ErrorActionPreference = "Stop"

# 1. Lettura configurazione base da backend/.env
function Read-DotEnv {
    param([string]$Path)
    $values = @{}
    if (Test-Path -LiteralPath $Path) {
        foreach ($line in Get-Content -LiteralPath $Path) {
            if ($line -match '^\s*(?:#.*)?$') { continue }
            if ($line -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$') {
                $key = $Matches[1]
                $value = $Matches[2] -replace '^["'']|["'']$'
                $values[$key] = $value
            }
        }
    }
    return $values
}

$backendRoot = Join-Path $PSScriptRoot "backend"
$backendValues = Read-DotEnv (Join-Path $backendRoot ".env")

$neo4jPassword = if (-not [string]::IsNullOrWhiteSpace($Neo4jPassword)) { $Neo4jPassword }
                 elseif ($backendValues["NEO4J_PASSWORD"]) { $backendValues["NEO4J_PASSWORD"] }
                 else { "change-me" }

$sourcePath = (Resolve-Path $SourceRepository).Path
New-Item -ItemType Directory -Force -Path $AnalysisOutput | Out-Null
$outputPath = (Resolve-Path $AnalysisOutput).Path

# 2. Impostazione variabili d'ambiente richieste dal backend
$env:POSTGRES_JDBC_URL = if ($backendValues["POSTGRES_JDBC_URL"]) { $backendValues["POSTGRES_JDBC_URL"] } else { "jdbc:postgresql://localhost:5432/legacy_discovery" }
$env:POSTGRES_USER = if ($backendValues["POSTGRES_USER"]) { $backendValues["POSTGRES_USER"] } else { "legacy" }
$env:POSTGRES_PASSWORD = if ($backendValues["POSTGRES_PASSWORD"]) { $backendValues["POSTGRES_PASSWORD"] } else { "change-me" }
$env:NEO4J_URI = if ($backendValues["NEO4J_URI"]) { $backendValues["NEO4J_URI"] } else { "bolt://localhost:7687" }
$env:NEO4J_USERNAME = if ($backendValues["NEO4J_USERNAME"]) { $backendValues["NEO4J_USERNAME"] } else { "neo4j" }
$env:NEO4J_PASSWORD = $neo4jPassword
$env:RAG_INPUT_DIRECTORY = $outputPath
$env:DISCOVERY_API_PORT = if ($backendValues["DISCOVERY_API_PORT"]) { $backendValues["DISCOVERY_API_PORT"] } else { "8081" }
$env:SOURCE_REPOSITORY = $sourcePath
$env:AI_NODE_URL = if ($backendValues["AI_NODE_URL"]) { $backendValues["AI_NODE_URL"] } else { "http://127.0.0.1:11434" }
$env:AI_MODEL = if ($backendValues["AI_MODEL"]) { $backendValues["AI_MODEL"] } else { "qwen2.5-coder:7b-instruct" }
$env:AI_TIMEOUT_SECONDS = if ($backendValues["AI_TIMEOUT_SECONDS"]) { $backendValues["AI_TIMEOUT_SECONDS"] } else { "300" }
$env:AI_RETRY_MAX_ATTEMPTS = if ($backendValues["AI_RETRY_MAX_ATTEMPTS"]) { $backendValues["AI_RETRY_MAX_ATTEMPTS"] } else { "5" }
$env:EMBEDDING_NODE_URL = if ($backendValues["EMBEDDING_NODE_URL"]) { $backendValues["EMBEDDING_NODE_URL"] } else { "" }
$env:EMBEDDING_MODEL = if ($backendValues["EMBEDDING_MODEL"]) { $backendValues["EMBEDDING_MODEL"] } else { "" }
$env:RERANK_MODEL = if ($backendValues["RERANK_MODEL"]) { $backendValues["RERANK_MODEL"] } else { "" }

# 3. Verifica presenza dei file già compilati
$runtime = Join-Path $PSScriptRoot ".runtime"
$neo4jHome = Join-Path $runtime "neo4j-community-$Neo4jVersion"
$backendJar = Get-ChildItem (Join-Path $backendRoot "discovery-api\target\discovery-api-*.jar") -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike "*original*" } | Select-Object -First 1

if (-not $backendJar) {
    throw "JAR del backend non trovato. Esegui prima la compilazione (mvn package) o lo script completo."
}

# 4. Avvio Neo4j
Write-Host "Avvio Neo4j..." -ForegroundColor Cyan
Start-Process -FilePath (Join-Path $neo4jHome "bin\neo4j.bat") -ArgumentList "console" -WorkingDirectory $PSScriptRoot

# 5. Avvio Backend Java
Write-Host "Avvio Backend Java..." -ForegroundColor Cyan
$logsPath = Join-Path $runtime "logs"
New-Item -ItemType Directory -Force -Path $logsPath | Out-Null
$backendStdoutLog = Join-Path $logsPath "backend.stdout.log"
$backendStderrLog = Join-Path $logsPath "backend.stderr.log"

$backendProcess = Start-Process -FilePath "java" `
    -ArgumentList @("-Xmx10g", "-jar", $backendJar.FullName) `
    -WorkingDirectory $PSScriptRoot `
    -RedirectStandardOutput $backendStdoutLog `
    -RedirectStandardError $backendStderrLog `
    -PassThru

Write-Host "Attesa disponibilità dell'API..."
$apiReady = $false
for ($attempt = 0; $attempt -lt 60; $attempt++) {
    if ($backendProcess.HasExited) {
        throw "Il backend Java si è arrestato prematuramente. Controlla i log in $logsPath"
    }
    try {
        $status = Invoke-RestMethod "http://localhost:$($env:DISCOVERY_API_PORT)/api/system/status"
        if ($status.status -eq "READY") {
            $apiReady = $true
            break
        }
    } catch {}
    Start-Sleep -Seconds 3
}

if (-not $apiReady) {
    throw "L'API non è diventata disponibile entro 3 minuti. Controlla i log in $logsPath"
}

# 6. Avvio Frontend Web
Write-Host "Avvio Frontend Web..." -ForegroundColor Cyan
Start-Process -FilePath "npm.cmd" -ArgumentList "run", "dev" -WorkingDirectory (Join-Path $PSScriptRoot "legacy-platform-web")

Write-Host "`nReverse Code avviato con successo!" -ForegroundColor Green
Write-Host "  Frontend: http://localhost:5173"
Write-Host "  Backend:  http://localhost:$($env:DISCOVERY_API_PORT)"
Write-Host "  Neo4j:    http://localhost:7474"
