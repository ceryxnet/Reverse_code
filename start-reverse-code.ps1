[CmdletBinding()]
#param(
#    [Parameter(Mandatory = $false)]
#    [string]$SourceRepository = "C:\Basket\AZURE",
#
#    [Parameter(Mandatory = $true)]
#    [string]$AnalysisOutput = (Join-Path $PSScriptRoot "analysis-output"),
#    [string]$Neo4jPassword,
#    [string]$Neo4jVersion = "5.26.12"
#)
#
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

if ($env:OS -ne "Windows_NT") {
    throw "Questo script supporta Windows. Su Linux usare start-reverse-code.sh."
}

function Read-DotEnv {
    param([string]$Path)

    $values = @{}
    foreach ($line in Get-Content -LiteralPath $Path) {
        if ($line -match '^\s*(?:#.*)?$') {
            continue
        }
        if ($line -notmatch '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*?)\s*$') {
            throw "Riga non valida nel file di configurazione $Path`: $line"
        }

        $key = $Matches[1]
        $value = $Matches[2]
        if ($value.Length -ge 2 -and
            (($value.StartsWith('"') -and $value.EndsWith('"')) -or
             ($value.StartsWith("'") -and $value.EndsWith("'")))) {
            $value = $value.Substring(1, $value.Length - 2)
        }
        $values[$key] = $value
    }
    return $values
}

function Get-PostgresConfiguration {
    param([hashtable]$Values)

    if ($Values.ContainsKey("POSTGRES_JDBC_URL") -and $Values["POSTGRES_JDBC_URL"]) {
        $jdbcUrl = $Values["POSTGRES_JDBC_URL"]
        $jdbcMatch = [regex]::Match(
            $jdbcUrl,
            '^jdbc:postgresql://(?<host>\[[^\]]+\]|[^/:?#]+)(?::(?<port>\d+))?/(?<database>[^?/#]+)(?:\?.*)?$'
        )
        if (-not $jdbcMatch.Success) {
            throw "POSTGRES_JDBC_URL in backend/.env deve includere host e nome database in formato jdbc:postgresql://host:porta/database."
        }
        $hostName = $jdbcMatch.Groups["host"].Value -replace '^\[|\]$'
        $port = if ($jdbcMatch.Groups["port"].Success) { [int]$jdbcMatch.Groups["port"].Value } else { 5432 }
        if ($port -lt 1 -or $port -gt 65535) {
            throw "La porta specificata in POSTGRES_JDBC_URL deve essere compresa tra 1 e 65535."
        }
        $database = [uri]::UnescapeDataString($jdbcMatch.Groups["database"].Value)
    }
    else {
        $hostName = if ($Values["POSTGRES_HOST"]) { $Values["POSTGRES_HOST"] } else { "localhost" }
        $portText = if ($Values["POSTGRES_PORT"]) { $Values["POSTGRES_PORT"] } else { "5432" }
        if ($portText -notmatch '^\d+$' -or [int]$portText -lt 1 -or [int]$portText -gt 65535) {
            throw "POSTGRES_PORT in backend/.env deve essere compreso tra 1 e 65535."
        }
        $port = [int]$portText
        $database = if ($Values["POSTGRES_DB"]) { $Values["POSTGRES_DB"] } else { "legacy_discovery" }
        $jdbcUrl = "jdbc:postgresql://${hostName}:$port/$database"
    }

    $user = if ($Values["POSTGRES_USER"]) { $Values["POSTGRES_USER"] } else { "legacy" }
    $password = $Values["POSTGRES_PASSWORD"]
    if (-not $password) {
        throw "POSTGRES_PASSWORD non è impostata in backend/.env."
    }
    return @{
        Host = $hostName
        Port = $port
        Database = $database
        User = $user
        Password = $password
        JdbcUrl = $jdbcUrl
    }
}

function Add-MachinePath {
    $machine = [Environment]::GetEnvironmentVariable("Path", "Machine")
    $user = [Environment]::GetEnvironmentVariable("Path", "User")
    $env:Path = "$machine;$user;$env:Path"
}

function Assert-Command {
    param([string]$Name, [string]$Package)
    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
        Write-Host "Installazione di $Package..."
        winget install --id $Package --exact --accept-source-agreements --accept-package-agreements --silent
        if ($LASTEXITCODE -ne 0) {
            throw "Installazione di $Package non riuscita (codice $LASTEXITCODE)."
        }
        Add-MachinePath
    }
    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
        throw "Il comando $Name non è disponibile dopo l'installazione. Aprire un nuovo terminale e riprovare."
    }
}

function Assert-SupportedNodeVersion {
    $minimumVersion = [version]"22.12.0"
    $nodeVersionOutput = & node --version
    if ($LASTEXITCODE -ne 0 -or $nodeVersionOutput -notmatch "^v?(\d+\.\d+\.\d+)") {
        throw "Impossibile determinare la versione di Node.js."
    }

    if ([version]$Matches[1] -lt $minimumVersion) {
        Write-Host "Aggiornamento di Node.js alla versione LTS supportata..."
        & winget install --id "OpenJS.NodeJS.LTS" --exact --accept-source-agreements --accept-package-agreements --silent --force
        if ($LASTEXITCODE -ne 0) {
            throw "Aggiornamento di Node.js non riuscito. Installare Node.js 22.12 o successivo e riprovare."
        }
        Add-MachinePath

        $nodeVersionOutput = & node --version
        if ($LASTEXITCODE -ne 0 -or $nodeVersionOutput -notmatch "^v?(\d+\.\d+\.\d+)" -or [version]$Matches[1] -lt $minimumVersion) {
            throw "È richiesto Node.js 22.12 o successivo. Versione rilevata: $nodeVersionOutput"
        }
    }
}

function Get-NewestFile {
    param([System.IO.FileInfo[]]$Files)
    $Files |
        Sort-Object -Property LastWriteTimeUtc -Descending |
        Select-Object -First 1
}

function Get-SourceFiles {
    param(
        [string]$Root,
        [string[]]$ExcludedDirectories
    )

    $pendingDirectories = [System.Collections.Generic.Stack[string]]::new()
    $pendingDirectories.Push($Root)
    while ($pendingDirectories.Count -gt 0) {
        $directory = $pendingDirectories.Pop()
        Get-ChildItem $directory -File
        foreach ($childDirectory in Get-ChildItem $directory -Directory) {
            if ($childDirectory.Name -notin $ExcludedDirectories) {
                $pendingDirectories.Push($childDirectory.FullName)
            }
        }
    }
}

if (-not (Get-Command winget -ErrorAction SilentlyContinue)) {
    throw "winget è richiesto per l'installazione automatica. Installare App Installer da Microsoft Store."
}

$backendRoot = Join-Path $PSScriptRoot "backend"
$backendEnvPath = Join-Path $backendRoot ".env"
if (-not (Test-Path -LiteralPath $backendEnvPath)) {
    throw "File backend/.env non trovato. Copiare backend/.env.example in backend/.env e configurare le credenziali PostgreSQL."
}
$backendValues = Read-DotEnv $backendEnvPath
$postgres = Get-PostgresConfiguration $backendValues

$neo4jPassword = if (-not [string]::IsNullOrWhiteSpace($Neo4jPassword)) {
    $Neo4jPassword
} elseif ($backendValues.ContainsKey("NEO4J_PASSWORD") -and
    -not [string]::IsNullOrWhiteSpace($backendValues["NEO4J_PASSWORD"])) {
    $backendValues["NEO4J_PASSWORD"]
} else {
    "change-me"
}

Assert-Command "java" "EclipseAdoptium.Temurin.25.JDK"
Assert-Command "node" "OpenJS.NodeJS.LTS"
Assert-SupportedNodeVersion

$mavenVersion = "3.9.11"
$mavenHome = Join-Path $PSScriptRoot ".runtime\apache-maven-$mavenVersion"
$mavenZip = Join-Path $PSScriptRoot ".runtime\apache-maven-$mavenVersion-bin.zip"
New-Item -ItemType Directory -Force -Path (Split-Path $mavenHome) | Out-Null
if (-not (Test-Path (Join-Path $mavenHome "bin\mvn.cmd"))) {
    if (-not (Test-Path $mavenZip)) {
        Invoke-WebRequest `
            "https://archive.apache.org/dist/maven/maven-3/$mavenVersion/binaries/apache-maven-$mavenVersion-bin.zip" `
            -OutFile $mavenZip
    }
    Expand-Archive $mavenZip -DestinationPath (Join-Path $PSScriptRoot ".runtime") -Force
}
$mavenCommand = Join-Path $mavenHome "bin\mvn.cmd"

$sourcePath = (Resolve-Path $SourceRepository).Path
New-Item -ItemType Directory -Force -Path $AnalysisOutput | Out-Null
$outputPath = (Resolve-Path $AnalysisOutput).Path

$runtime = Join-Path $PSScriptRoot ".runtime"
$neo4jHome = Join-Path $runtime "neo4j-community-$Neo4jVersion"
$neo4jZip = Join-Path $runtime "neo4j-community-$Neo4jVersion-windows.zip"
New-Item -ItemType Directory -Force -Path $runtime | Out-Null
if (-not (Test-Path $neo4jHome)) {
    if (-not (Test-Path $neo4jZip)) {
        Invoke-WebRequest "https://dist.neo4j.org/neo4j-community-$Neo4jVersion-windows.zip" -OutFile $neo4jZip
    }
    Expand-Archive $neo4jZip -DestinationPath $runtime
}

$neo4jSystemDatabase = Join-Path $neo4jHome "data\databases\system"
$neo4jInitialAuthFile = Join-Path $neo4jHome "data\dbms\auth.ini"
if (-not (Test-Path $neo4jSystemDatabase) -and
    -not (Test-Path $neo4jInitialAuthFile)) {
    & (Join-Path $neo4jHome "bin\neo4j-admin.bat") dbms set-initial-password $neo4jPassword
    if ($LASTEXITCODE -ne 0) {
        throw "Impostazione della password iniziale Neo4j fallita. Controllare Java e i log dell'installer Neo4j."
    }
}

$env:POSTGRES_JDBC_URL = $postgres.JdbcUrl
$env:POSTGRES_USER = $postgres.User
$env:POSTGRES_PASSWORD = $postgres.Password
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
$psqlPath = (Get-Command "psql.exe" -ErrorAction SilentlyContinue).Source
if (-not $psqlPath) {
    $postgresInstallRoot = Join-Path $env:ProgramFiles "PostgreSQL"
    if (Test-Path $postgresInstallRoot) {
        $psqlPath = Get-ChildItem $postgresInstallRoot -Directory |
            ForEach-Object { Join-Path $_.FullName "bin\psql.exe" } |
            Where-Object { Test-Path $_ } |
            Select-Object -First 1
    }
}
if (-not $psqlPath) {
    throw "Il client PostgreSQL psql.exe non è disponibile. Installare i PostgreSQL Command Line Tools e aggiungere la cartella bin al PATH."
}

$previousPostgresPassword = $env:PGPASSWORD
try {
    $env:PGPASSWORD = $postgres.Password
    Write-Host "Verifica connessione a PostgreSQL $($postgres.Host):$($postgres.Port)/$($postgres.Database)..."
    & $psqlPath -X -w -h $postgres.Host -p $postgres.Port -U $postgres.User -d $postgres.Database -v "ON_ERROR_STOP=1" -c "SELECT 1" *> $null
    if ($LASTEXITCODE -ne 0) {
        throw "Connessione a PostgreSQL non riuscita. Verificare host, porta, database, credenziali e che il server sia raggiungibile."
    }

    $vectorExtension = & $psqlPath -X -w -h $postgres.Host -p $postgres.Port -U $postgres.User -d $postgres.Database -v "ON_ERROR_STOP=1" -tAc "SELECT 1 FROM pg_extension WHERE extname='vector'"
    if ($LASTEXITCODE -ne 0) {
        throw "Impossibile verificare pgvector nel database $($postgres.Database)."
    }
    if ($null -eq $vectorExtension -or $vectorExtension.ToString().Trim() -ne "1") {
        throw "pgvector non è abilitato nel database $($postgres.Database). Installare pgvector sul server e creare l'estensione con: CREATE EXTENSION vector;"
    }
}
finally {
    if ($null -eq $previousPostgresPassword) {
        Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
    }
    else {
        $env:PGPASSWORD = $previousPostgresPassword
    }
}

$backendJarPath = Join-Path $backendRoot "discovery-api\target\discovery-api-*.jar"
$backendJar = Get-ChildItem $backendJarPath -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike "*original*" } |
    Select-Object -First 1
$backendSources = Get-SourceFiles $backendRoot @("target", ".git")
$newestBackendSource = Get-NewestFile $backendSources
if (-not $backendJar -or
    ($newestBackendSource -and $newestBackendSource.LastWriteTimeUtc -gt $backendJar.LastWriteTimeUtc)) {
    Write-Host "Compilazione backend..."
    & $mavenCommand -f (Join-Path $backendRoot "pom.xml") clean package -DskipTests
    if ($LASTEXITCODE -ne 0) {
        throw "Compilazione backend fallita (codice $LASTEXITCODE)."
    }
}
else {
    Write-Host "Backend invariato: riutilizzo $($backendJar.Name)."
}

$frontendRoot = Join-Path $PSScriptRoot "legacy-platform-web"
$frontendPackage = Join-Path $frontendRoot "package.json"
$frontendLock = Join-Path $frontendRoot "package-lock.json"
$nodeModules = Join-Path $frontendRoot "node_modules"
$installedLock = Join-Path $nodeModules ".package-lock.json"
$dependencyFiles = @($frontendPackage, $frontendLock) |
    Where-Object { Test-Path $_ } |
    ForEach-Object { Get-Item $_ }
$newestDependencyFile = Get-NewestFile $dependencyFiles
$installedLockFile = Get-Item $installedLock -ErrorAction SilentlyContinue
if (-not (Test-Path $nodeModules) -or
    -not $installedLockFile -or
    ($newestDependencyFile -and $installedLockFile.LastWriteTimeUtc -lt $newestDependencyFile.LastWriteTimeUtc)) {
    Write-Host "Installazione dipendenze frontend..."
    Push-Location $frontendRoot
    try {
        & npm ci
        if ($LASTEXITCODE -ne 0) {
            throw "Installazione delle dipendenze frontend fallita (codice $LASTEXITCODE)."
        }
    }
    finally {
        Pop-Location
    }
}

$frontendOutput = Join-Path $frontendRoot "dist\index.html"
$frontendSources = Get-SourceFiles $frontendRoot @("node_modules", "dist", ".git") |
    Where-Object {
        $_.Name -notlike "*.tsbuildinfo"
    }
$newestFrontendSource = Get-NewestFile $frontendSources
$frontendOutputFile = Get-Item $frontendOutput -ErrorAction SilentlyContinue
if (-not $frontendOutputFile -or
    ($newestFrontendSource -and $newestFrontendSource.LastWriteTimeUtc -gt $frontendOutputFile.LastWriteTimeUtc)) {
    Write-Host "Compilazione frontend..."
    Push-Location $frontendRoot
    try {
        & npm run build
        if ($LASTEXITCODE -ne 0) {
            throw "Compilazione frontend fallita (codice $LASTEXITCODE)."
        }
    }
    finally {
        Pop-Location
    }
}
else {
    Write-Host "Frontend invariato: riutilizzo build esistente."
}

$backendJar = Get-ChildItem $backendJarPath -ErrorAction SilentlyContinue |
    Where-Object { $_.Name -notlike "*original*" } |
    Select-Object -First 1
if (-not $backendJar) {
    throw "Il JAR del backend non è stato creato: $backendJarPath"
}

Start-Process -FilePath (Join-Path $neo4jHome "bin\neo4j.bat") -ArgumentList "console" -WorkingDirectory $PSScriptRoot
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
        $backendLogs = @(
            Get-Content $backendStdoutLog -Tail 40 -ErrorAction SilentlyContinue
            Get-Content $backendStderrLog -Tail 40 -ErrorAction SilentlyContinue
        ) -join [Environment]::NewLine
        throw "Il backend Java si è arrestato con codice $($backendProcess.ExitCode). Log: $backendStdoutLog e $backendStderrLog`n$backendLogs"
    }

    try {
        $status = Invoke-RestMethod "http://localhost:8081/api/system/status"
        if ($status.status -eq "READY") {
            $apiReady = $true
            break
        }
    } catch {
    }
    Start-Sleep -Seconds 3
}

if (-not $apiReady) {
    $backendLogs = @(
        Get-Content $backendStdoutLog -Tail 40 -ErrorAction SilentlyContinue
        Get-Content $backendStderrLog -Tail 40 -ErrorAction SilentlyContinue
    ) -join [Environment]::NewLine
    throw "L'API non è diventata disponibile entro 3 minuti. Log backend: $backendStdoutLog e $backendStderrLog`n$backendLogs"
}

Start-Process -FilePath "npm.cmd" -ArgumentList "run", "dev" -WorkingDirectory (Join-Path $PSScriptRoot "legacy-platform-web")

Write-Host "Reverse Code avviato:"
Write-Host "  Frontend: http://localhost:5173"
Write-Host "  Backend:  http://localhost:8081"
Write-Host "  Neo4j:    http://localhost:7474"
Write-Host "  Sorgenti locali: $sourcePath"
Write-Host "  Output locale:   $outputPath"
