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

function Invoke-Psql {
    param(
        [string[]]$Arguments,
        [string]$Password
    )

    $ErrorActionPreference = "Continue"
    $hadPassword = Test-Path Env:PGPASSWORD
    $previousPassword = $env:PGPASSWORD
    try {
        $env:PGPASSWORD = $Password
        $output = @(& $script:PsqlPath @Arguments 2>&1)
        $exitCode = $LASTEXITCODE
        if ($exitCode -ne 0) {
            throw "psql è terminato con codice $exitCode.`n$($output -join [Environment]::NewLine)"
        }
        return $output
    }
    finally {
        if ($hadPassword) {
            $env:PGPASSWORD = $previousPassword
        } else {
            Remove-Item Env:PGPASSWORD -ErrorAction SilentlyContinue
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
$postgresJdbcUrl = Get-ConfigValue $config "POSTGRES_JDBC_URL" ""
if ($postgresJdbcUrl) {
    $jdbcMatch = [regex]::Match(
        $postgresJdbcUrl,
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
}

if ($postgresHost -in @("host.docker.internal", "postgres")) {
    $postgresHost = "localhost"
}
if ($postgresPort -notmatch '^\d+$' -or [int]$postgresPort -lt 1 -or [int]$postgresPort -gt 65535) {
    throw "POSTGRES_PORT deve essere compresa tra 1 e 65535."
}

$neo4jUser = Get-ConfigValue $config "NEO4J_USER" "neo4j"
$neo4jAuthPassword = if (-not [string]::IsNullOrWhiteSpace($Neo4jPassword)) {
    $Neo4jPassword
} else {
    Get-ConfigValue $config "NEO4J_PASSWORD" "change-me"
}
$neo4jUri = Get-ConfigValue $config "NEO4J_URI" "bolt://localhost:7687"
$neo4jUri = $neo4jUri -replace '^(neo4j|bolt)(\+s{1,2})?://(neo4j|host\.docker\.internal)(?=[:/]|$)', '$1$2://localhost'

$script:PsqlPath = (Get-Command "psql.exe" -ErrorAction SilentlyContinue).Source
if (-not $script:PsqlPath) {
    $script:PsqlPath = (Get-Command "psql" -ErrorAction SilentlyContinue).Source
}
if (-not $script:PsqlPath) {
    throw "psql non trovato. Installare il client PostgreSQL o aggiungerlo al PATH."
}

$cypherShell = (Get-Command "cypher-shell" -ErrorAction SilentlyContinue).Source
if (-not $cypherShell) {
    $neo4jHomes = Get-ChildItem -LiteralPath (Join-Path $PSScriptRoot ".runtime") `
        -Directory -Filter "neo4j-community-*" -ErrorAction SilentlyContinue |
        Sort-Object Name -Descending
    foreach ($home in $neo4jHomes) {
        $candidate = Join-Path $home.FullName "bin\cypher-shell.bat"
        if (Test-Path -LiteralPath $candidate -PathType Leaf) {
            $cypherShell = $candidate
            break
        }
    }
}
if (-not $cypherShell) {
    throw "cypher-shell non trovato. Installarlo o aggiungerlo al PATH."
}
$script:CypherShellPath = $cypherShell

$jsonlFiles = @(Get-ChildItem -LiteralPath $outputPath -File -Filter "*.jsonl" -Recurse)
Write-Host "Reset Reverse Code (senza Docker)"
Write-Host "  JSONL:      $($jsonlFiles.Count) file in $outputPath"
Write-Host "  PostgreSQL: $postgresDatabase@$postgresHost`:$postgresPort"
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

$psqlArguments = @(
    "-X", "-v", "ON_ERROR_STOP=1", "-q",
    "-h", $postgresHost, "-p", $postgresPort,
    "-U", $postgresUser, "-d", $postgresDatabase
)
[void](Invoke-Psql -Arguments ($psqlArguments + @("-c", "SELECT 1")) -Password $postgresPassword)

$script:CypherShellArguments = @(
    "--address", $neo4jUri,
    "--format", "plain",
    "-u", $neo4jUser,
    "-p", $neo4jAuthPassword
)
$connectionResult = Invoke-CypherShell "RETURN 1;"
if ($connectionResult.ExitCode -ne 0) {
    throw "Impossibile collegarsi a Neo4j tramite $neo4jUri.`n$($connectionResult.Output -join [Environment]::NewLine)"
}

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

$truncateSql = @'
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
'@
[void](Invoke-Psql -Arguments ($psqlArguments + @("-c", $truncateSql)) -Password $postgresPassword)
Write-Host "PostgreSQL: tabelle applicative svuotate."

foreach ($file in $jsonlFiles) {
    Remove-Item -LiteralPath $file.FullName -Force
}
Write-Host "JSONL: $($jsonlFiles.Count) file eliminati."
Write-Host "Reset completato."
