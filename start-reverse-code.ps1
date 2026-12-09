[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$SourceRepository,

    [string]$AnalysisOutput = (Join-Path $PSScriptRoot "analysis-output"),
    [string]$PostgresAdminPassword = "postgres",
    [string]$PostgresAppPassword = "change-me",
    [string]$Neo4jPassword = $PostgresAppPassword,
    [ValidateRange(1, 65535)]
    [int]$PostgresPort = 5432,
    [string]$Neo4jVersion = "5.26.12"
)

$ErrorActionPreference = "Stop"

if ($env:OS -ne "Windows_NT") {
    throw "Questo script supporta Windows. Su Linux usare start-reverse-code.sh."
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
    & (Join-Path $neo4jHome "bin\neo4j-admin.bat") dbms set-initial-password $Neo4jPassword
    if ($LASTEXITCODE -ne 0) {
        throw "Impostazione della password iniziale Neo4j fallita. Controllare Java e i log dell'installer Neo4j."
    }
}

$env:POSTGRES_JDBC_URL = "jdbc:postgresql://localhost:$PostgresPort/legacy_discovery"
$env:POSTGRES_USER = "legacy"
$env:POSTGRES_PASSWORD = $PostgresAppPassword
$env:NEO4J_URI = "bolt://localhost:7687"
$env:NEO4J_USERNAME = "neo4j"
$env:NEO4J_PASSWORD = $Neo4jPassword
$env:RAG_INPUT_DIRECTORY = $outputPath
$env:DISCOVERY_API_PORT = "8081"
$env:SOURCE_REPOSITORY = $sourcePath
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
    throw "PostgreSQL non è installato o psql.exe non è disponibile. Installare PostgreSQL localmente e aggiungere la sua cartella bin al PATH."
}

$previousPostgresPassword = $env:PGPASSWORD
try {
    $env:PGPASSWORD = $PostgresAdminPassword
    Write-Host "Verifica PostgreSQL locale con pgvector..."
    $postgresReady = $false
    & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "postgres" -v "ON_ERROR_STOP=1" -c "SELECT 1" *> $null
    $postgresReady = $LASTEXITCODE -eq 0
    if (-not $postgresReady) {
        $postgresServices = @(Get-Service -Name "postgresql*" -ErrorAction SilentlyContinue)
        $postgresService = $postgresServices |
            Where-Object { $_.Status -eq "Running" } |
            Select-Object -First 1
        if (-not $postgresService) {
            $postgresService = $postgresServices | Select-Object -First 1
            if ($postgresService) {
                Write-Host "Avvio del servizio PostgreSQL locale..."
                Start-Service -InputObject $postgresService
            }
        }

        for ($attempt = 0; $attempt -lt 60; $attempt++) {
            & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "postgres" -v "ON_ERROR_STOP=1" -c "SELECT 1" *> $null
            if ($LASTEXITCODE -eq 0) {
                $postgresReady = $true
                break
            }
            Start-Sleep -Seconds 2
        }
    }
    if (-not $postgresReady) {
        throw "PostgreSQL locale non è raggiungibile sulla porta $PostgresPort. Avviare il servizio e verificare la password amministratore passata con -PostgresAdminPassword."
    }

    $escapedAdminPassword = $PostgresAdminPassword.Replace("'", "''")
    $escapedAppPassword = $PostgresAppPassword.Replace("'", "''")
    $roleExists = & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "postgres" -v "ON_ERROR_STOP=1" -tAc "SELECT 1 FROM pg_roles WHERE rolname='legacy'"
    if ($LASTEXITCODE -ne 0) {
        throw "Impossibile verificare il ruolo legacy nel PostgreSQL locale."
    }
    $roleExistsText = if ($null -eq $roleExists) { "" } else { $roleExists.ToString().Trim() }
    if ($roleExistsText -eq "1") {
        $roleSql = "ALTER ROLE legacy WITH LOGIN PASSWORD '$escapedAppPassword';"
    }
    else {
        $roleSql = "CREATE ROLE legacy LOGIN PASSWORD '$escapedAppPassword';"
    }
    & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "postgres" -v "ON_ERROR_STOP=1" -c "ALTER ROLE postgres WITH PASSWORD '$escapedAdminPassword'; $roleSql"
    if ($LASTEXITCODE -ne 0) {
        throw "Configurazione dei ruoli PostgreSQL fallita."
    }

    $databaseExists = & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "postgres" -v "ON_ERROR_STOP=1" -tAc "SELECT 1 FROM pg_database WHERE datname='legacy_discovery'"
    if ($LASTEXITCODE -ne 0) {
        throw "Impossibile verificare il database legacy_discovery."
    }
    $databaseExistsText = if ($null -eq $databaseExists) { "" } else { $databaseExists.ToString().Trim() }
    if ($databaseExistsText -ne "1") {
        & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "postgres" -v "ON_ERROR_STOP=1" -c "CREATE DATABASE legacy_discovery OWNER legacy;"
        if ($LASTEXITCODE -ne 0) {
            throw "Creazione del database legacy_discovery fallita."
        }
    }
    else {
        & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "postgres" -v "ON_ERROR_STOP=1" -c "ALTER DATABASE legacy_discovery OWNER TO legacy;"
        if ($LASTEXITCODE -ne 0) {
            throw "Impostazione del proprietario del database legacy_discovery fallita."
        }
    }
    & $psqlPath -X -w -h "127.0.0.1" -p $PostgresPort -U "postgres" -d "legacy_discovery" -v "ON_ERROR_STOP=1" -c "CREATE EXTENSION IF NOT EXISTS vector;"
    if ($LASTEXITCODE -ne 0) {
        throw "Installazione dell'estensione pgvector fallita. Installare pgvector per la versione del PostgreSQL locale e riprovare."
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

$backendRoot = Join-Path $PSScriptRoot "backend"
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
