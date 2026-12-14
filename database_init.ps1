# Configurazione parametri
$PgBinPath = "C:\Program Files\PostgreSQL\17\bin"
$PgHost = "localhost"
$PgPort = "5432"
$SuperUser = "postgres"

$NewDb = "legacy_discovery"
$NewUser = "legacy"
$NewPass = "change-me"

# Aggiunge temporaneamente la cartella bin di PostgreSQL al PATH della sessione
if (Test-Path $PgBinPath) {
    $env:Path = "$PgBinPath;$env:Path"
} else {
    Write-Warning "Percorso $PgBinPath non trovato. Assicurati che psql sia nel PATH di sistema."
}

# Chiede la password dell'utente amministratore postgres
$SecurePass = Read-Host "Inserisci la password per l'utente '$SuperUser'" -AsSecureString
$BSTR = [System.Runtime.InteropServices.Marshal]::SecureStringToBSTR($SecurePass)
$env:PGPASSWORD = [System.Runtime.InteropServices.Marshal]::PtrToStringAuto($BSTR)

try {
    Write-Host "1. Creazione dell'utente '$NewUser'..." -ForegroundColor Cyan
    psql -h $PgHost -p $PgPort -U $SuperUser -d postgres -v ON_ERROR_STOP=1 -c "CREATE USER $NewUser WITH PASSWORD '$NewPass';"

    Write-Host "2. Creazione del database '$NewDb'..." -ForegroundColor Cyan
    psql -h $PgHost -p $PgPort -U $SuperUser -d postgres -v ON_ERROR_STOP=1 -c "CREATE DATABASE $NewDb OWNER $NewUser;"

    Write-Host "3. Assegnazione privilegi..." -ForegroundColor Cyan
    psql -h $PgHost -p $PgPort -U $SuperUser -d postgres -v ON_ERROR_STOP=1 -c "GRANT ALL PRIVILEGES ON DATABASE $NewDb TO $NewUser;"

    Write-Host "4. Abilitazione estensione 'vector' in '$NewDb'..." -ForegroundColor Cyan
    psql -h $PgHost -p $PgPort -U $SuperUser -d $NewDb -v ON_ERROR_STOP=1 -c "CREATE EXTENSION IF NOT EXISTS vector;"

    Write-Host "Operazione completata con successo!" -ForegroundColor Green
}
catch {
    Write-Error "Si è verificato un errore durante l'esecuzione: $_"
}
finally {
    # Pulisce la password dalla memoria della sessione
    Remove-Item Env:\PGPASSWORD -ErrorAction SilentlyContinue
}
