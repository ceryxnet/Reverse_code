[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$SourceRepository,

    [string]$AnalysisOutput = (Join-Path $PSScriptRoot "analysis-output"),
    [string]$PostgresAdminPassword = "postgres",
    [string]$PostgresAppPassword = "change-me",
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
        Add-MachinePath
    }
    if (-not (Get-Command $Name -ErrorAction SilentlyContinue)) {
        throw "Il comando $Name non è disponibile dopo l'installazione. Aprire un nuovo terminale e riprovare."
    }
}

if (-not (Get-Command winget -ErrorAction SilentlyContinue)) {
    throw "winget è richiesto per l'installazione automatica. Installare App Installer da Microsoft Store."
}

Assert-Command "java" "EclipseAdoptium.Temurin.25.JDK"
Assert-Command "node" "OpenJS.NodeJS.LTS"
Assert-Command "psql" "PostgreSQL.PostgreSQL.16"

$mavenVersion = "3.9.11"
$mavenHome = Join-Path $PSScriptRoot ".runtime\apache-maven-$mavenVersion"
if (-not (Get-Command mvn -ErrorAction SilentlyContinue)) {
    $mavenZip = Join-Path $PSScriptRoot ".runtime\apache-maven-$mavenVersion-bin.zip"
    New-Item -ItemType Directory -Force -Path (Split-Path $mavenHome) | Out-Null
    if (-not (Test-Path $mavenZip)) {
        Invoke-WebRequest `
            "https://archive.apache.org/dist/maven/maven-3/$mavenVersion/binaries/apache-maven-$mavenVersion-bin.zip" `
            -OutFile $mavenZip
    }
    if (-not (Test-Path $mavenHome)) {
        Expand-Archive $mavenZip -DestinationPath (Join-Path $PSScriptRoot ".runtime")
    }
    $env:Path = "$(Join-Path $mavenHome "bin");$env:Path"
}

$postgresBin = Join-Path ${env:ProgramFiles} "PostgreSQL\16\bin"
if (-not (Get-Command psql -ErrorAction SilentlyContinue) -and (Test-Path $postgresBin)) {
    $env:Path = "$postgresBin;$env:Path"
}

$sourcePath = (Resolve-Path $SourceRepository).Path
New-Item -ItemType Directory -Force -Path $AnalysisOutput | Out-Null
$outputPath = (Resolve-Path $AnalysisOutput).Path

$postgresService = Get-Service | Where-Object {
    $_.Name -like "postgresql*" -and $_.Status -ne "Running"
} | Select-Object -First 1
if ($postgresService) {
    Start-Service $postgresService.Name
}

$env:PGPASSWORD = $PostgresAdminPassword
$roleExists = & psql -U postgres -h localhost -tAc "SELECT 1 FROM pg_roles WHERE rolname='legacy'" 2>$null
if (-not $roleExists -or $roleExists.ToString().Trim() -ne "1") {
    $escapedPassword = $PostgresAppPassword.Replace("'", "''")
    & psql -U postgres -h localhost -v ON_ERROR_STOP=1 -c "CREATE ROLE legacy LOGIN PASSWORD '$escapedPassword';"
}
$databaseExists = & psql -U postgres -h localhost -tAc "SELECT 1 FROM pg_database WHERE datname='legacy_discovery'" 2>$null
if (-not $databaseExists -or $databaseExists.ToString().Trim() -ne "1") {
    & psql -U postgres -h localhost -v ON_ERROR_STOP=1 -c "CREATE DATABASE legacy_discovery OWNER legacy;"
}

$runtime = Join-Path $PSScriptRoot ".runtime"
$neo4jHome = Join-Path $runtime "neo4j-community-$Neo4jVersion"
$neo4jZip = Join-Path $runtime "neo4j-community-$Neo4jVersion-windows.zip"
New-Item -ItemType Directory -Force -Path $runtime | Out-Null
if (-not (Test-Path $neo4jHome)) {
    if (-not (Test-Path $neo4jZip)) {
        Invoke-WebRequest "https://dist.neo4j.org/neo4j-community-$Neo4jVersion-windows.zip" -OutFile $neo4jZip
    }
    Expand-Archive $neo4jZip -DestinationPath $runtime
    & (Join-Path $neo4jHome "bin\neo4j-admin.bat") dbms set-initial-password $PostgresAppPassword
}

$env:POSTGRES_JDBC_URL = "jdbc:postgresql://localhost:5432/legacy_discovery"
$env:POSTGRES_USER = "legacy"
$env:POSTGRES_PASSWORD = $PostgresAppPassword
$env:NEO4J_URI = "bolt://localhost:7687"
$env:NEO4J_USERNAME = "neo4j"
$env:NEO4J_PASSWORD = $PostgresAppPassword
$env:RAG_INPUT_DIRECTORY = $outputPath
$env:DISCOVERY_API_PORT = "8081"

Write-Host "Compilazione backend e frontend..."
& mvn -f (Join-Path $PSScriptRoot "backend\pom.xml") clean package -DskipTests
Push-Location (Join-Path $PSScriptRoot "legacy-platform-web")
npm ci
npm run build
Pop-Location

Start-Process -FilePath (Join-Path $neo4jHome "bin\neo4j.bat") -ArgumentList "console" -WorkingDirectory $PSScriptRoot
$backendJar = Get-ChildItem (Join-Path $PSScriptRoot "backend\discovery-api\target\discovery-api-*.jar") |
    Where-Object { $_.Name -notlike "*original*" } |
    Select-Object -First 1
Start-Process -FilePath "java" -ArgumentList @("-Xmx10g", "-jar", $backendJar.FullName) -WorkingDirectory $PSScriptRoot
Start-Process -FilePath "npm.cmd" -ArgumentList "run", "dev" -WorkingDirectory (Join-Path $PSScriptRoot "legacy-platform-web")

Write-Host "Attesa disponibilità dell'API..."
for ($attempt = 0; $attempt -lt 60; $attempt++) {
    try {
        $status = Invoke-RestMethod "http://localhost:8081/api/system/status"
        if ($status.status -eq "READY") {
            Write-Host "Reverse Code avviato:"
            Write-Host "  Frontend: http://localhost:5173"
            Write-Host "  Backend:  http://localhost:8081"
            Write-Host "  Neo4j:    http://localhost:7474"
            Write-Host "  Sorgenti locali: $sourcePath"
            Write-Host "  Output locale:   $outputPath"
            exit 0
        }
    } catch {
        Start-Sleep -Seconds 3
    }
}

throw "L'API non è diventata disponibile entro 3 minuti."
