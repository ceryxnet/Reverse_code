[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [string]$OutputRepository = $(if ($env:OUTPUT_REPOSITORY) {
        $env:OUTPUT_REPOSITORY
    } elseif ($env:ANALYSIS_OUTPUT) {
        $env:ANALYSIS_OUTPUT
    } else {
        Join-Path $PSScriptRoot "analysis-output"
    }),

    [string]$Neo4jPassword,

    [switch]$Yes
)

$ErrorActionPreference = "Stop"

function Read-DotEnv {
    param([string]$Path)

    $values = @{}
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) {
        return $values
    }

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

function Get-ConfigValue {
    param(
        [hashtable]$Values,
        [string]$Key,
        [string]$Default
    )

    $environmentValue = [Environment]::GetEnvironmentVariable($Key)
    if (-not [string]::IsNullOrWhiteSpace($environmentValue)) {
        return $environmentValue
    }
    if ($Values.ContainsKey($Key) -and -not [string]::IsNullOrWhiteSpace($Values[$Key])) {
        return $Values[$Key]
    }
    return $Default
}

function Invoke-PostgresJdbc {
    param([ValidateSet("check", "truncate")][string]$Operation)

    $ErrorActionPreference = "Continue"
    $hadPassword = Test-Path Env:REVERSE_CODE_PG_PASSWORD
    $previousPassword = $env:REVERSE_CODE_PG_PASSWORD
    try {
        $env:REVERSE_CODE_PG_PASSWORD = $script:PostgresPassword
        $output = @(& $script:JavaPath `
            "--class-path" $script:PostgresDriverPath `
            $script:PostgresHelperPath `
            $Operation `
            $script:PostgresConnectionUrl `
            $script:PostgresUser 2>&1)
        $exitCode = $LASTEXITCODE
        if ($exitCode -ne 0) {
            throw "Connessione/operazione PostgreSQL via JDBC fallita (codice $exitCode).`n$($output -join [Environment]::NewLine)"
        }
        return $output
    }
    finally {
        if ($hadPassword) {
            $env:REVERSE_CODE_PG_PASSWORD = $previousPassword
        } else {
            Remove-Item Env:REVERSE_CODE_PG_PASSWORD -ErrorAction SilentlyContinue
        }
    }
}

function Invoke-CypherShell {
    param([string]$Query)

    $ErrorActionPreference = "Continue"
    $output = @(& $script:CypherShellPath @script:CypherShellArguments $Query 2>&1)
    return @{
        ExitCode = $LASTEXITCODE
        Output = $output
    }
}

function Test-Neo4jConnection {
    $result = Invoke-CypherShell "RETURN 1;"
    return @{
        Connected = ($result.ExitCode -eq 0)
        Output = $result.Output
    }
}

function Test-Neo4jPort {
    param([uri]$Uri)

    $port = if ($Uri.IsDefaultPort -or $Uri.Port -lt 1) { 7687 } else { $Uri.Port }
    $client = [System.Net.Sockets.TcpClient]::new()
    try {
        return $client.ConnectAsync($Uri.Host, $port).Wait(1000) -and $client.Connected
    } catch {
        return $false
    } finally {
        $client.Dispose()
    }
}

function Ensure-Neo4jRunning {
    $connection = Test-Neo4jConnection
    if ($connection.Connected) {
        return
    }

    $uri = [uri]$script:Neo4jUri
    if ($uri.Host -notin @("localhost", "127.0.0.1", "::1")) {
        throw "Neo4j non è raggiungibile su $script:Neo4jUri. L'avvio automatico è possibile solo per un Neo4j locale. Dettagli: $($connection.Output -join [Environment]::NewLine)"
    }
    if (Test-Neo4jPort $uri) {
        throw "La porta Neo4j $($uri.Host):$($uri.Port) risponde, ma cypher-shell non riesce ad autenticarsi o ad eseguire query. Verificare credenziali e database. Dettagli: $($connection.Output -join [Environment]::NewLine)"
    }
    if (-not $script:Neo4jServerPath) {
        throw "Neo4j non è raggiungibile su $script:Neo4jUri e non trovo neo4j.bat sotto .runtime. Avvialo manualmente o verifica l'installazione locale."
    }

    Write-Host "Neo4j non è attivo: avvio il server locale in una nuova finestra..."
    try {
        $neo4jProcess = Start-Process `
            -FilePath $script:Neo4jServerPath `
            -ArgumentList "console" `
            -WorkingDirectory $script:Neo4jHome `
            -PassThru
    } catch {
        throw "Impossibile avviare Neo4j in modalità console: $($_.Exception.Message)"
    }

    for ($attempt = 0; $attempt -lt 60; $attempt++) {
        Start-Sleep -Seconds 2
        if ($neo4jProcess.HasExited) {
            throw "Il processo Neo4j si è arrestato durante l'avvio. Consultare i log in $($script:Neo4jHome)\logs."
        }
        $connection = Test-Neo4jConnection
        if ($connection.Connected) {
            Write-Host "Neo4j è attivo."
            return
        }
    }
    throw "Neo4j è stato avviato ma non è diventato disponibile entro 120 secondi.`n$($connection.Output -join [Environment]::NewLine)"
}

$config = @{}
foreach ($configPath in @(
    (Join-Path $PSScriptRoot ".env"),
    (Join-Path $PSScriptRoot "backend\.env")
)) {
    foreach ($entry in (Read-DotEnv $configPath).GetEnumerator()) {
        $config[$entry.Key] = $entry.Value
    }
}

$outputPath = [System.IO.Path]::GetFullPath($OutputRepository)
if (-not (Test-Path -LiteralPath $outputPath)) {
    New-Item -ItemType Directory -Force -Path $outputPath | Out-Null
}
$outputPath = (Resolve-Path -LiteralPath $outputPath).Path
$rootPath = (Resolve-Path -LiteralPath $PSScriptRoot).Path.TrimEnd('\')
if ($outputPath.TrimEnd('\') -eq $rootPath -or
    [System.IO.Path]::GetPathRoot($outputPath) -eq $outputPath) {
    throw "Directory output non sicura: $outputPath"
}

$postgresHost = Get-ConfigValue $config "POSTGRES_HOST" "localhost"
$postgresPort = Get-ConfigValue $config "POSTGRES_PORT" "5432"
$postgresDatabase = Get-ConfigValue $config "POSTGRES_DB" "legacy_discovery"
$postgresUser = Get-ConfigValue $config "POSTGRES_USER" "legacy"
$postgresPassword = Get-ConfigValue $config "POSTGRES_PASSWORD" "change-me"
$postgresConnectionUrl = Get-ConfigValue $config "POSTGRES_JDBC_URL" ""
if ($postgresConnectionUrl) {
    $jdbcMatch = [regex]::Match(
        $postgresConnectionUrl,
        '^jdbc:postgresql://(?<host>\[[^\]]+\]|[^/:?#]+)(?::(?<port>\d+))?/(?<database>[^?/#]+)(?:\?.*)?$'
    )
    if (-not $jdbcMatch.Success) {
        throw "POSTGRES_JDBC_URL deve essere nel formato jdbc:postgresql://host:porta/database."
    }
    $postgresHost = $jdbcMatch.Groups["host"].Value -replace '^\[|\]$', ''
    $postgresPort = if ($jdbcMatch.Groups["port"].Success) {
        $jdbcMatch.Groups["port"].Value
    } else {
        "5432"
    }
    $postgresDatabase = [uri]::UnescapeDataString($jdbcMatch.Groups["database"].Value)
} else {
    $postgresConnectionUrl = "jdbc:postgresql://${postgresHost}:$postgresPort/$postgresDatabase"
}

if ($postgresHost -in @("host.docker.internal", "postgres")) {
    $postgresHost = "localhost"
    $postgresConnectionUrl = $postgresConnectionUrl -replace `
        '^(jdbc:postgresql://)(host\.docker\.internal|postgres)(?=[:/])', '$1localhost'
}
if ($postgresPort -notmatch '^\d+$' -or [int]$postgresPort -lt 1 -or [int]$postgresPort -gt 65535) {
    throw "La porta PostgreSQL deve essere compresa tra 1 e 65535."
}

$neo4jUser = Get-ConfigValue $config "NEO4J_USER" "neo4j"
$neo4jAuthPassword = if (-not [string]::IsNullOrWhiteSpace($Neo4jPassword)) {
    $Neo4jPassword
} else {
    Get-ConfigValue $config "NEO4J_PASSWORD" "change-me"
}
$neo4jUri = Get-ConfigValue $config "NEO4J_URI" "bolt://localhost:7687"
$neo4jUri = $neo4jUri -replace '^(neo4j|bolt)(\+s{1,2})?://(neo4j|host\.docker\.internal)(?=[:/]|$)', '$1$2://localhost'

$script:JavaPath = (Get-Command "java.exe" -ErrorAction SilentlyContinue).Source
if (-not $script:JavaPath) {
    $script:JavaPath = (Get-Command "java" -ErrorAction SilentlyContinue).Source
}
if (-not $script:JavaPath) {
    throw "Java non trovato. Installare un JDK compatibile e aggiungerlo al PATH."
}

$postgresDriverRoot = Join-Path $HOME ".m2\repository\org\postgresql\postgresql"
$postgresDrivers = @(Get-ChildItem -LiteralPath $postgresDriverRoot `
    -Filter "postgresql-*.jar" -File -Recurse -ErrorAction SilentlyContinue)
if ($postgresDrivers.Count -eq 0) {
    throw "Driver PostgreSQL JDBC non trovato nella cache Maven ($postgresDriverRoot). Eseguire prima la build Maven del backend."
}
$postgresDriver = $postgresDrivers |
    Sort-Object {
        try {
            [version](($_.BaseName -replace '^postgresql-', ''))
        } catch {
            [version]"0.0"
        }
    } -Descending |
    Select-Object -First 1
$script:PostgresDriverPath = $postgresDriver.FullName
$script:PostgresConnectionUrl = $postgresConnectionUrl
$script:PostgresUser = $postgresUser
$script:PostgresPassword = $postgresPassword

$neo4jHomes = @(Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot ".runtime") `
    -Directory -Filter "neo4j-community-*" -ErrorAction SilentlyContinue |
    Sort-Object Name -Descending)
$cypherShell = (Get-Command "cypher-shell" -ErrorAction SilentlyContinue).Source
$script:Neo4jHome = $null
$script:Neo4jServerPath = $null
foreach ($neo4jHome in $neo4jHomes) {
    $candidate = Join-Path $neo4jHome.FullName "bin\cypher-shell.bat"
    if (Test-Path -LiteralPath $candidate -PathType Leaf) {
        if (-not $cypherShell) {
            $cypherShell = $candidate
        }
        $serverCandidate = Join-Path $neo4jHome.FullName "bin\neo4j.bat"
        if (Test-Path -LiteralPath $serverCandidate -PathType Leaf) {
            $script:Neo4jHome = $neo4jHome.FullName
            $script:Neo4jServerPath = $serverCandidate
            break
        }
    }
}
if (-not $cypherShell) {
    throw "cypher-shell non trovato. Installarlo o aggiungerlo al PATH."
}
$script:CypherShellPath = $cypherShell
$script:Neo4jUri = $neo4jUri

$jsonlFiles = @(Get-ChildItem -LiteralPath $outputPath -File -Filter "*.jsonl" -Recurse)
Write-Host "Reset Reverse Code (senza Docker)"
Write-Host "  JSONL:      $($jsonlFiles.Count) file in $outputPath"
Write-Host "  PostgreSQL: $postgresDatabase@$postgresHost`:$postgresPort (JDBC)"
Write-Host "  Neo4j:      $neo4jUri (tutti i nodi e le relazioni)"
Write-Host ""
Write-Host "L'operazione non elimina repository sorgente, schema Flyway, indici o vincoli."
Write-Host "Fermare manualmente il backend prima del reset."

if (-not $Yes) {
    $confirmation = Read-Host "Confermare il reset completo [yes/NO]"
    if ($confirmation -cne "yes") {
        Write-Host "Reset annullato."
        exit 0
    }
}

$postgresHelperDirectory = Join-Path ([System.IO.Path]::GetTempPath()) (
    "reverse-code-reset-" + [guid]::NewGuid().ToString("N")
)
New-Item -ItemType Directory -Path $postgresHelperDirectory | Out-Null
$script:PostgresHelperPath = Join-Path $postgresHelperDirectory "ReverseCodePostgresReset.java"
$postgresHelperSource = @'
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Properties;

public class ReverseCodePostgresReset {
    private static final String TRUNCATE_SQL = """
        DO $$
        DECLARE
            tables_to_clear text;
        BEGIN
            SELECT string_agg(format('%I.%I', schemaname, tablename), ', ' ORDER BY tablename)
              INTO tables_to_clear
              FROM pg_tables
             WHERE schemaname = 'public'
               AND tablename <> 'flyway_schema_history';

            IF tables_to_clear IS NOT NULL THEN
                EXECUTE 'TRUNCATE TABLE ' || tables_to_clear || ' RESTART IDENTITY CASCADE';
            END IF;
        END
        $$;
        """;

    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Expected operation, JDBC URL, and user");
        }

        Properties properties = new Properties();
        properties.setProperty("user", args[2]);
        properties.setProperty("password", System.getenv("REVERSE_CODE_PG_PASSWORD"));
        DriverManager.setLoginTimeout(15);

        try (Connection connection = DriverManager.getConnection(args[1], properties)) {
            if ("check".equals(args[0])) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute("SELECT 1");
                }
            } else if ("truncate".equals(args[0])) {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(TRUNCATE_SQL);
                }
            } else {
                throw new IllegalArgumentException("Unsupported operation: " + args[0]);
            }
        }
    }
}
'@
[System.IO.File]::WriteAllText(
    $script:PostgresHelperPath,
    $postgresHelperSource,
    [System.Text.UTF8Encoding]::new($false)
)

try {
    [void](Invoke-PostgresJdbc -Operation "check")

    $script:CypherShellArguments = @(
        "--address", $neo4jUri,
        "--format", "plain",
        "-u", $neo4jUser,
        "-p", $neo4jAuthPassword
    )
    Ensure-Neo4jRunning

    $neo4jDeleted = 0
    while ($true) {
        $batchResult = Invoke-CypherShell `
            "MATCH (n) WITH n LIMIT 500 DETACH DELETE n RETURN count(*) AS deleted;"
        if ($batchResult.ExitCode -ne 0) {
            throw "Il reset Neo4j è fallito.`n$($batchResult.Output -join [Environment]::NewLine)"
        }

        $numericLines = @(
            foreach ($line in $batchResult.Output) {
                if ("$line" -match '^\s*(\d+)\s*$') {
                    [long]$Matches[1]
                }
            }
        )
        if ($numericLines.Count -eq 0) {
            throw "Neo4j: risposta batch non valida.`n$($batchResult.Output -join [Environment]::NewLine)"
        }

        $batchDeleted = $numericLines[-1]
        if ($batchDeleted -eq 0) {
            break
        }
        $neo4jDeleted += $batchDeleted
        Write-Host "Neo4j: $neo4jDeleted nodi eliminati..."
    }
    Write-Host "Neo4j: $neo4jDeleted nodi e relative relazioni eliminati."

    [void](Invoke-PostgresJdbc -Operation "truncate")
    Write-Host "PostgreSQL: tabelle applicative svuotate."

    foreach ($file in $jsonlFiles) {
        Remove-Item -LiteralPath $file.FullName -Force
    }
    Write-Host "JSONL: $($jsonlFiles.Count) file eliminati."
    Write-Host "Reset completato."
}
finally {
    Remove-Item -LiteralPath $postgresHelperDirectory -Recurse -Force -ErrorAction SilentlyContinue
}
