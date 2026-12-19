# Manuale di avvio e analisi — Reverse Code

## 1. Scopo della piattaforma

Reverse Code è una piattaforma offline per analizzare applicazioni legacy basate su:

- Java 6 e bytecode Java;
- Struts, JSP, EJB/JNDI e Spring XML/annotation;
- IBM DB2, SQL, DDL e SQL PL;
- EAR, WAR e JAR;
- dipendenze tra componenti, flussi end-to-end e regole di business.

La piattaforma è composta da:

| Componente | Tecnologia | Porta predefinita |
|---|---|---:|
| Frontend web | React, Vite, Nginx | `5173` |
| API e pipeline | Java 25, Spring Boot 3 | `8081` |
| PostgreSQL/pgvector | PostgreSQL locale (Linux) / server esistente (Windows) | `5432` |
| Neo4j | Neo4j 5 Community | `7474`/`7687` |
| Nodo AI opzionale | Ollama/llama.cpp compatibile | `11434` |

Il repository contiene due build Maven. Per l'applicazione corrente usare **`backend/`**. I moduli Maven nella radice, come `legacy-platform-pipeline`, rappresentano una precedente implementazione e non sono quelli avviati da `docker-compose.yml`.

---

## 2. Prerequisiti

### Avvio con Docker

Installare:

1. Docker Engine;
2. Docker Compose v2, disponibile tramite `docker compose`;
3. almeno 8 GB di RAM disponibili per PostgreSQL locale, 8 GB per Neo4j e memoria aggiuntiva per il backend.

Verifica:

```bash
docker --version
docker compose version
```

### Avvio locale per sviluppo

Installare:

1. JDK 25;
2. Maven 3.9 o successivo;
3. Node.js e npm;
4. PostgreSQL raggiungibile con pgvector e Docker per Neo4j, oppure servizi equivalenti già disponibili.

Verifica:

```bash
java -version
mvn -version
node --version
npm --version
```

> Il backend è compilato con `maven.compiler.release=25`. Una JVM precedente a 25 non è sufficiente.

---

## 3. Configurazione iniziale

Eseguire i comandi dalla radice del progetto:

```bash
cd /home/ceryx/Documents/RM/Reverse_code
cp .env.example .env
```

Aprire `.env` e modificare almeno:

```dotenv
POSTGRES_PASSWORD=una-password-locale
NEO4J_PASSWORD=una-password-locale
AI_NODE_URL=http://host.docker.internal:11434
```

Sostituire l'indirizzo IP del nodo AI solo se si intende usare l'estrazione semantica. Le pipeline deterministiche e il RAG testuale non richiedono il nodo AI.

Non inserire credenziali reali nei file versionati.

---

## 4. Avvio completo con Docker Compose

### 4.1 Prima esecuzione

Dalla radice:

```bash
docker compose up -d neo4j
docker compose up -d --build backend frontend
```

Il primo `--build` può richiedere alcuni minuti perché Maven e npm scaricano le dipendenze.

### 4.2 Verifica dei contenitori

```bash
docker compose ps
docker compose logs --tail=100 backend
docker compose logs --tail=100 frontend
```

### 4.3 Verifica dell'API

```bash
curl -fsS http://localhost:8081/api/system/status
```

Una risposta valida contiene, tra gli altri campi:

```json
{
  "service": "legacy-discovery-backend",
  "status": "READY",
  "pipelines": 15
}
```

Aprire:

- frontend: <http://localhost:5173>;
- API backend: <http://localhost:8081>;
- Neo4j Browser: <http://localhost:7474>;
- PostgreSQL: `localhost:5432`, database `legacy_discovery`.

### 4.4 Arresto e riavvio

```bash
docker compose stop
docker compose start
```

Per arrestare e rimuovere i contenitori senza cancellare i volumi dei database:

```bash
docker compose down
```

Per cancellare i volumi Docker, incluso il volume Neo4j, usare solo se realmente
desiderato:

```bash
docker compose down -v
```

Il comando non elimina il database PostgreSQL locale.

---

## 5. Avvio locale per sviluppo

Il backend richiede PostgreSQL e pgvector installati localmente e già attivi.
Neo4j è necessario solo per caricare il knowledge graph.

### 5.1 Avviare i database

```bash
docker compose up -d neo4j
```

### 5.2 Compilare il backend

```bash
cd backend
mvn clean test
```

### 5.3 Avviare l'API Spring Boot

```bash
cd backend
mvn clean package -DskipTests
java -Xmx10g -jar discovery-api/target/discovery-api-0.1.0-SNAPSHOT.jar
```

Se il database è su un host diverso, esportare le variabili prima del comando Java:

```bash
export POSTGRES_JDBC_URL='jdbc:postgresql://localhost:5432/legacy_discovery'
export POSTGRES_USER='legacy'
export POSTGRES_PASSWORD='una-password-locale'
export RAG_INPUT_DIRECTORY='/percorso/assoluto/output-analisi'
```

### 5.4 Avviare il frontend

In un altro terminale:

```bash
cd legacy-platform-web
npm ci
npm run dev
```

Aprire <http://localhost:5173>. Vite inoltra le richieste `/api` a `http://localhost:8081`.

---

## 6. Come passare il codice da analizzare

### 6.1 Principio fondamentale

Le API **non ricevono un upload di sorgenti**. Il parametro `repository`, o l'equivalente parametro della pipeline, è un percorso del filesystem che deve essere visibile al processo Java.

Il codice non viene quindi inviato come JSON:

```json
{"repository": "...contenuto del progetto..."}
```

ma come percorso form/query parameter:

```bash
curl -X POST \
  'http://localhost:8081/api/pipelines/source-discovery?repository=/input/legacy-app'
```

Il percorso è relativo al filesystem del backend:

- con avvio locale, può essere un percorso assoluto della macchina;
- con Docker, deve essere un percorso interno al contenitore, per esempio `/input/legacy-app`.

### 6.2 Preparare il repository sorgente

Il percorso può contenere:

- file `.java`;
- JSP/JSPX;
- configurazioni XML Struts, Spring, EJB e Tiles;
- file `.properties`;
- SQL, DDL, DB2 e SQL PL;
- JAR, WAR, EAR e, per l'analisi di call graph, classi `.class`.

Non è necessario compilare il progetto legacy. È consigliabile fornire, quando possibile, sia sorgenti sia EAR/WAR/JAR e dump DB2.

Queste cartelle sono escluse automaticamente dall'inventario:

- `.git`;
- `.svn`;
- `target`;
- `build`;
- `node_modules`;
- `.idea`.

### 6.3 Passaggio con avvio locale

Usare direttamente un percorso assoluto leggibile:

```bash
export LEGACY_REPOSITORY='/percorso/assoluto/applicazione-legacy'
```

Esempio:

```bash
curl -X POST \
  --data-urlencode "repository=${LEGACY_REPOSITORY}" \
  --data-urlencode "report=/percorso/assoluto/output-analisi/inventory.json" \
  http://localhost:8081/api/pipelines/source-discovery
```

### 6.4 Passaggio con Docker: bind mount consigliato

Il file Compose corrente non monta automaticamente il codice legacy. Creare `compose.override.yml` nella radice:

```yaml
services:
  backend:
    environment:
      RAG_INPUT_DIRECTORY: /app/rag-output
    volumes:
      - /percorso/assoluto/applicazione-legacy:/input/legacy-app:ro
      - ./analysis-output:/app/rag-output
```

Creare la cartella di output e ricreare il backend:

```bash
mkdir -p analysis-output
docker compose up -d --build backend
```

Da questo momento il codice host `/percorso/assoluto/applicazione-legacy` è visibile al backend come:

```text
/input/legacy-app
```

E i risultati scritti in `/app/rag-output` restano disponibili sull'host in `analysis-output/`.

Il mount `:ro` impedisce alle pipeline di modificare i sorgenti legacy.

### 6.5 Verifica del mount

```bash
docker compose exec backend ls -la /input/legacy-app
docker compose exec backend ls -la /app/rag-output
```

Se `/input/legacy-app` è vuoto o non esiste, correggere il percorso host nel file override prima di avviare le pipeline.

---

## 7. Avvio di un'analisi completa

Le pipeline scrivono artefatti JSONL. Per permettere alle fasi successive, al frontend e al RAG di leggerli, usare una **stessa cartella di output**.

Negli esempi Docker:

- sorgente: `/input/legacy-app`;
- DDL/SQL DB2: `/input/legacy-app/db2`;
- output: `/app/rag-output`.

Per l'avvio locale sostituire questi valori con percorsi host assoluti.

### 7.1 Fase 1 — Inventario dei sorgenti

```bash
curl -fsS -X POST \
  --data-urlencode "repository=/input/legacy-app" \
  --data-urlencode "report=/app/rag-output/repository_inventory_summary.json" \
  http://localhost:8081/api/pipelines/source-discovery
```

Questa fase calcola hash SHA-256, dimensioni, linee di codice e stato `NEW`, `MODIFIED`, `UNCHANGED` o `DELETED`. I metadati sono salvati in PostgreSQL.

### 7.2 Fase 2 — Struts, EJB e Spring

Usare i tre endpoint deterministici:

```bash
curl -fsS -X POST \
  --data-urlencode "repository=/input/legacy-app" \
  --data-urlencode "output=/app/rag-output/struts-output.jsonl" \
  http://localhost:8081/api/pipelines/struts-web-discovery

curl -fsS -X POST \
  --data-urlencode "repository=/input/legacy-app" \
  --data-urlencode "output=/app/rag-output/ejb-output.jsonl" \
  http://localhost:8081/api/pipelines/ejb-jndi-discovery

curl -fsS -X POST \
  --data-urlencode "repository=/input/legacy-app" \
  --data-urlencode "output=/app/rag-output/spring-output.jsonl" \
  http://localhost:8081/api/pipelines/spring-discovery
```

Gli endpoint `/api/pipelines/phase2/...` sono implementazioni alternative più specifiche delle stesse categorie. Non è necessario eseguirle se sono state già eseguite le tre chiamate precedenti.

### 7.3 Fase 3 — DB2 e lineage

Analisi offline del DDL:

```bash
curl -fsS -X POST \
  --data-urlencode "mode=OFFLINE_DDL" \
  --data-urlencode "directory=/input/legacy-app/db2" \
  --data-urlencode "output=/app/rag-output/db2-catalog.jsonl" \
  http://localhost:8081/api/pipelines/phase3/db2/catalog
```

Il parametro `directory` deve puntare a file DDL/SQL sotto il percorso montato. La modalità `ONLINE_JDBC` è dichiarata ma non implementata dal controller corrente senza un `DataSource` DB2 configurato.

Lineage SQL e JDBC:

```bash
curl -fsS -X POST \
  --data-urlencode "repository=/input/legacy-app" \
  --data-urlencode "output=/app/rag-output/db2-lineage-output.jsonl" \
  http://localhost:8081/api/pipelines/db2-lineage
```

L'endpoint legge Java, SQL, DB2, SQL PL, XML e properties a seconda della variante usata. Gestisce anche `WITH UR`, `FETCH FIRST`, `MERGE`, `VALUES` e `CALL`.

### 7.4 Fase 4 — Call graph

```bash
curl -fsS -X POST \
  --data-urlencode "repository=/input/legacy-app" \
  --data-urlencode "output=/app/rag-output/callgraph-output.jsonl" \
  http://localhost:8081/api/pipelines/call-graph
```

Questa fase considera sorgenti Java e artefatti `.class`, JAR, WAR ed EAR.

### 7.5 Flussi end-to-end

Questa fase richiede gli output Struts/EJB/Spring/DB2 precedenti nella stessa cartella:

```bash
curl -fsS -X POST \
  --data-urlencode "pipelineOutputDirectory=/app/rag-output" \
  --data-urlencode "output=/app/rag-output/enterprise-e2e-output.jsonl" \
  http://localhost:8081/api/pipelines/enterprise-e2e-flow
```

Genera correlazioni del tipo:

```text
JSP/schermata -> Struts Action -> EJB/Spring -> DAO -> DB2
```

### 7.6 Knowledge graph

Prima costruire il batch Neo4j:

```bash
curl -fsS -X POST \
  --data-urlencode "pipelineOutputDirectory=/app/rag-output" \
  --data-urlencode "outputDirectory=/app/rag-output/graph" \
  http://localhost:8081/api/pipelines/knowledge-graph
```

Poi caricarlo in Neo4j:

```bash
curl -fsS -X POST \
  --data-urlencode "graphDirectory=/app/rag-output/graph" \
  http://localhost:8081/phase4/graph/load
```

Il caricamento usa `MERGE`, quindi le riesecuzioni sono pensate per essere idempotenti.

### 7.7 Estrazione semantica con nodo AI

Il nodo AI è opzionale per le fasi precedenti, ma necessario per questa fase.
La sezione **SETUP AI** del Pipeline Runner supporta Ollama, LM Studio, llama.cpp
e il provider remoto OpenAI compatibile. Le URL predefinite sono rispettivamente
`http://host.docker.internal:11434`, `http://host.docker.internal:1234` e
`http://host.docker.internal:8080`; per OpenAI è `https://api.openai.com`.
Per il provider remoto selezionare **OpenAI (remoto)** e inserire la API key
nel campo **API key**: viene inviata come Bearer token e mantenuta solo in
memoria nella pagina, non in `sessionStorage` o negli URL. Usare l'URL base del
servizio OpenAI compatibile (senza `/v1`). Se il server gira sull'host e il
backend in Docker, usare `host.docker.internal`: `127.0.0.1` nel container
identifica il container stesso. Verificare prima la disponibilità:

```bash
# Ollama
curl -fsS http://127.0.0.1:11434/api/tags
# LM Studio o llama.cpp
curl -fsS http://127.0.0.1:1234/v1/models
```

Avviare l'analisi:

```bash
curl -fsS -X POST \
  --data-urlencode "repository=/input/legacy-app" \
  --data-urlencode "outputDirectory=/app/rag-output/semantic" \
  --data-urlencode "provider=ollama" \
  --data-urlencode "aiNodeUrl=http://host.docker.internal:11434" \
  --data-urlencode "modelName=qwen2.5-coder:7b-instruct" \
  http://localhost:8081/api/pipelines/semantic-extraction
```

Con il backend in Docker è possibile lasciare nel campo UI anche
`http://127.0.0.1:11434`: l'API lo traduce automaticamente in
`http://host.docker.internal:11434`. Con avvio locale Windows/Linux non
containerizzato, `127.0.0.1` resta invece l'indirizzo corretto dell'host.

La fase:

- esclude getter/setter, DTO e metodi di solo logging;
- limita il payload inviato al nodo AI;
- applica timeout, retry e circuit breaker;
- salva le risposte riuscite nella cache SHA-256.

Prima del triage viene verificato `/api/tags` per Ollama oppure `/v1/models`
per LM Studio, llama.cpp e OpenAI. L'inferenza usa `/v1/chat/completions` per
tutti i provider; quando è configurata, la API key viene inviata in entrambi i
passaggi. LM Studio deve avere "Serve on Local Network" abilitato; un server
llama.cpp deve ascoltare su `0.0.0.0`. Un URL non assoluto restituisce HTTP
400; un endpoint non raggiungibile o non valido restituisce HTTP 502 con il
dettaglio dell'errore. La verifica è limitata a dieci secondi.

Il prompt richiede al modello una risposta divisa in capitoli Markdown
(`Scopo`, `Regole di business`, `Validazioni`, `Autorizzazioni`, `Calcoli e
formule`, `Esito`, `Evidenze nel sorgente`, `Limiti e punti non verificati`).
La pagina **Semantic AI Output** normalizza anche JSON, Markdown e testo libero
storico in sezioni leggibili con elenchi puntati. Tutto il traffico verso il
Nodo 2, inclusi system prompt, prompt utente, nomi dei capitoli e risposta
persistita, usa esclusivamente l'inglese. La lingua selezionata nell'interfaccia
traduce le etichette ma non modifica il contenuto grezzo scambiato con l'LLM.

### Che cosa fa esattamente l'estrazione semantica

La pipeline analizza soltanto metodi Java selezionati da un triage statico:

1. percorre ricorsivamente il repository escludendo `.git`, `target`, `build`
   e `node_modules`;
2. interpreta ogni sorgente Java senza compilare il progetto legacy;
3. calcola per ogni metodo una complessità ciclomatica approssimata;
4. esclude getter/setter, `is*`, `toString`, `equals`, `hashCode`, classi
   DTO/Bean e metodi contenenti esclusivamente logging;
5. mantiene metodi con accesso SQL/JDBC o DB2 (`DB_ACCESS`), complessità
   maggiore di 2 (`COMPLEXITY`) oppure annotazioni business
   (`ANNOTATED_BUSINESS`);
6. limita il frammento sorgente a 6.000 caratteri e il prompt a 12.000;
7. chiede al modello regole business, formule, validazioni, vincoli di
   autorizzazione ed esito, includendo file, classe, metodo e riga;
8. salva la risposta per SHA-256 del prompt più nome modello;
9. scrive un `SEMANTIC_FINDING` JSONL con sorgente, metodo, riga, stato,
   risposta e timestamp.

La risposta AI non sostituisce il codice legacy. Conserva i riferimenti
tecnologici e alimenta business discovery, modello agnostico e documentazione.

### Esecuzione granulare Nodo AI

Il catalogo AI del repository esaminato identifica 25 domini, 92 combinazioni
dominio/modulo e tre ragioni di triage. Il Pipeline Runner permette di filtrare
per:

- dominio intero;
- modulo;
- package prefix;
- `DB_ACCESS`, `COMPLEXITY` o `ANNOTATED_BUSINESS`;
- file Java esatto;
- metodo esatto;
- offset e dimensione lotto.

Il selettore **Modulo** mostra, per ogni dominio e modulo di appartenenza,
tutte le classi Java del package `ejb`, comprese quelle senza metodi
attualmente candidati al triage semantico. La selezione di una classe
valorizza automaticamente il relativo **File sorgente esatto**; lo stesso
campo offre i file EJB del dominio selezionato come autocompletamento
ricercabile. Le classi del package `ejb` sono incluse nel triage iniziale

Il catalogo iniziale contiene soltanto riepiloghi di dominio e modulo. I file
Java EJB vengono caricati on demand quando si seleziona il modulo, evitando di
trasferire o renderizzare migliaia di opzioni durante la scansione di corpus
grandi. L'elenco **AI CANDIDATES** è paginato a 100 righe e lo scan si ferma
appena raggiunge il batch richiesto. Le classi del package `ejb` sono incluse nel triage iniziale
anche quando i metodi hanno complessità bassa o non hanno annotazioni, con
ragione `EJB_BUSINESS`. Getter, setter, DTO e metodi di solo logging restano
esclusi. Quando si seleziona un file esatto, **Mostra candidati** elenca i
relativi metodi come selezione manuale.

Quando si imposta un modulo o un package prefix, l'elenco dei candidati usa
una selezione manuale completa del relativo ambito: tutte le classi Java e i
loro metodi business vengono mostrati fino al limite impostato nel campo
“Candidati per lotto”. I metodi che contengono anche logica applicativa non
vengono più esclusi se presentano una chiamata di logging; sono esclusi solo
i metodi realmente costituiti esclusivamente da logging.

È inoltre possibile caricare i candidati del filtro ed eseguire un singolo
metodo con il relativo pulsante.

Ogni scope produce un file autonomo:

```text
semantic/semantic-findings-<dominio>-<scope-sha256>.jsonl
```

La cache `semantic-response-cache.jsonl` è condivisa. Le esecuzioni granulari
non cancellano i risultati degli altri domini e possono essere rieseguite
idempotentemente.

### Semantic AI Output

La pagina **Semantic AI Output** naviga i risultati prodotti dalla pipeline AI
per il repository selezionato, inclusi gli output granulari. Filtra per dominio,
modulo, package, motivo di triage, stato, file, metodo e testo della risposta.
La pipeline Nodo 1 non genera risposte AI: eseguire l'estrazione semantica AI
per popolare questa pagina.

La lista è paginata; selezionando una riga si visualizzano risposta completa,
classe, file e riga, dominio/modulo, modello, scope e timestamp. I riferimenti
sorgente permettono di verificare direttamente l'evidenza usata dal modello.

```text
GET /api/semantic-results?repository=nome-repository
```
Senza `repository` l'API legge il precedente percorso globale `semantic/`.

### 7.8 Business discovery

```bash
curl -fsS -X POST \
  --data-urlencode "pipelineOutputDirectory=/app/rag-output" \
  --data-urlencode "output=/app/rag-output/business-discovery-output.jsonl" \
  http://localhost:8081/api/pipelines/business-discovery
```

### 7.9 Modello tecnologicamente neutro

```bash
curl -fsS -X POST \
  --data-urlencode "pipelineOutputDirectory=/app/rag-output" \
  --data-urlencode "output=/app/rag-output/agnostic-model-output.jsonl" \
  http://localhost:8081/api/pipelines/technology-agnostic-model
```

### 7.10 Modernizzazione e DDD

```bash
curl -fsS -X POST \
  --data-urlencode "pipelineOutputDirectory=/app/rag-output" \
  --data-urlencode "outputDirectory=/app/rag-output/modernization" \
  http://localhost:8081/api/pipelines/modernization-ddd
```

### 7.11 Generazione documentazione

```bash
curl -fsS -X POST \
  --data-urlencode "pipelineOutputDirectory=/app/rag-output" \
  --data-urlencode "outputDirectory=/app/rag-output/generated-documentation" \
  http://localhost:8081/api/pipelines/documentation
```

Gli output includono Markdown, AsciiDoc, HTML, Mermaid, PlantUML, Draw.io e gli eventuali contratti OpenAPI/AsyncAPI.

### Viste web Modernization & DDD e Documentation

- **Modernization & DDD** presenta gli artefatti per bounded context, con filtri
  dominio, tipo e ricerca. Il pannello analista mostra aggregati, command,
  eventi, evidenze legacy e link tecnologici.
- **Documentation** raggruppa gli output in Documentation, Architecture, API
  Contracts, Diagrams e Site. Selezionando un file viene mostrato il contenuto
  completo in anteprima.

Le viste leggono gli artefatti direttamente da
`/app/rag-output/modernization/` e
`/app/rag-output/generated-documentation/`.

Su host, con il mount consigliato, i risultati sono in:

```text
./analysis-output/
```

---

## 8. Usare i risultati nel frontend

Il frontend non avvia le pipeline e non permette l'upload del codice. Mostra i file JSONL presenti nella directory `RAG_INPUT_DIRECTORY`.

Con Docker assicurarsi che:

```text
RAG_INPUT_DIRECTORY=/app/rag-output
```

coincida con la directory in cui le chiamate REST hanno scritto i risultati.

Verificare ciò che il backend vede:

```bash
curl -fsS 'http://localhost:8081/api/pipeline/stats'
curl -fsS 'http://localhost:8081/api/pipeline/facts?limit=20'
```

Dopo aver generato i JSONL, aprire o aggiornare <http://localhost:5173>. Le sezioni disponibili sono:

- Executive Dashboard;
- Source Explorer;
- Knowledge Graph;
- E2E Flow Viewer;
- Business Rules;
- DB2 Lineage;
- EJB Catalog;
- RAG Chat.

### E2E Flow Viewer

E2E Flow Viewer usa caricamento paginato: mostra al massimo 100 flussi per
pagina invece di renderizzare l'intero catalogo. Sono disponibili dropdown per
action, servizio EJB/Spring, tabella DB2 e stato risolto/irrisolto, oltre alla
ricerca libera su action, servizio, DAO e tabella.

### Business Rules

Le regole business sono memorizzate come record `BUSINESS_CONCEPT` con
`conceptKind=BUSINESS_RULE`. La pagina filtra questo sotto-tipo dal catalogo,
mostra area funzionale, descrizione ed evidenze sorgente e consente l'aggiorna-
mento senza rigenerare le pipeline. Se il catalogo è vuoto, eseguire almeno una
estrazione semantica riuscita e poi **Business discovery**.

### Source Explorer

Source Explorer mostra tutti i file inventariati del repository legacy, non solo
i primi fatti JSONL. I file sono paginati e filtrabili per tipo:

- Java/JSP/XML/properties/SQL;
- template e report compilati;
- asset web;
- immagini;
- documenti;
- font;
- altri formati.

È possibile cercare nel percorso, cambiare pagina e aprire il contenuto di un
file in una finestra modale. L'anteprima è limitata a 2 MiB; immagini, report
compilati e altri binari vengono riconosciuti senza essere renderizzati come
testo. I path assoluti e i path con `../` sono rifiutati dal backend.

### Knowledge Graph interrogabile

**Knowledge Graph** non visualizza una sequenza artificiale di fatti: interroga
Neo4j e mostra la topologia estratta dal repository legacy. Sono rappresentati:

- package, classi e metodi Java;
- schermate/JSP e action Struts;
- EJB e bean Spring, con classe di implementazione;
- flussi end-to-end;
- query/metodi DAO e tabelle DB2;
- file sorgente come nodi di provenienza.

Le relazioni principali sono `CALLS`, `CONTAINS`, `ROUTES_TO`,
`IMPLEMENTED_BY`, `TRIGGERS_FLOW`, `INVOKES_EJB`, `INVOKES_SPRING`,
`EXECUTES_METHOD` e `ACCESSES_DB2`.

Usare il campo di ricerca per classi, azioni, servizi o tabelle; selezionare un
nodo per espanderne il vicinato. Il pannello laterale mostra metadati e
riferimenti sorgente. I caricamenti sono idempotenti e rimuovono nodi/relazioni
I caricamenti successivi sono idempotenti e si aggiungono allo stesso grafo
globale: caricare un secondo repository non elimina nodi e relazioni del primo.
La vista **Flussi E2E** dispone il percorso dal punto di ingresso
Struts/Servlet attraverso classi e servizi fino a tabelle DB2 oppure oggetti
funzione.

Per evitare visualizzazioni troppo dense, la mappa è suddivisa in quattro viste:

- **Architettura**: schermate, action, EJB e Spring;
- **Flussi E2E**: action, servizi, metodi DAO e DB2;
- **Codice**: package, classi, metodi e provenienza;
- **Dati**: tabelle, metodi e accessi DB2.

Ogni vista mostra al massimo 24 nodi e 36 relazioni. Selezionando un nodo si
apre una quinta modalità focalizzata con layout radiale: il nodo selezionato è
al centro e sono mostrati soltanto 24 elementi del vicinato. Il pulsante
**Torna alla panoramica** ripristina la vista architetturale. Le etichette
delle relazioni sono disattivate per impostazione predefinita e possono essere
abilitate quando serve ispezionare il tipo preciso dell'arco.

Il grafo mostrato dal frontend è una visualizzazione sintetica dei fatti caricati. La consultazione completa del grafo Neo4j è disponibile nel Neo4j Browser.

---

## 9. Interrogare il risultato con RAG

### Query GET

```bash
curl -G \
  --data-urlencode 'q=quali regole modificano il cliente' \
  --data-urlencode 'limit=5' \
  http://localhost:8081/api/rag/query
```

### Query POST

```bash
curl -fsS -X POST \
  -H 'Content-Type: application/json' \
  -d '{"query":"mostra il flusso che accede alla tabella CLIENTI","limit":5}' \
  http://localhost:8081/api/rag/query
```

Le risposte includono:

- testo di evidenza;
- fatti corrispondenti;
- score;
- riferimenti a file e riga Java;
- oggetti DB2 e identificativi di regola, quando presenti.

La pagina RAG mostra inizialmente i primi 5 risultati. Il pulsante **Mostra
altri** carica ulteriori gruppi da 5 mantenendo ranking, citazioni e score
complessivo; il totale disponibile è indicato nel messaggio di ricerca.

---

## 10. Riesecuzione incrementale

Le pipeline usano hash SHA-256 o checkpoint basati sul contenuto. Dopo una modifica al codice:

1. lasciare invariati il percorso sorgente e la cartella output;
2. rieseguire l'inventario;
3. rieseguire le pipeline interessate;
4. rieseguire le fasi aggregate che consumano quegli output;
5. rigenerare documentazione e verificare frontend/RAG.

Esempio minimo dopo una modifica Java:

1. `source-discovery`;
2. `call-graph`;
3. `semantic-extraction`, se il nodo AI è disponibile;
4. `enterprise-e2e-flow`;
5. `business-discovery`;
6. `technology-agnostic-model`;
7. `modernization-ddd`;
8. `documentation`.

---

## 11. Tabella degli endpoint disponibili

| Categoria | Metodo | Endpoint | Input principale |
|---|---|---|---|
| Stato API | GET | `/api/system/status` | nessuno |
| Inventario | POST | `/api/pipelines/source-discovery` | `repository`, `report` |
| Struts/JSP | POST | `/api/pipelines/struts-web-discovery` | `repository`, `output` |
| EJB/JNDI | POST | `/api/pipelines/ejb-jndi-discovery` | `repository`, `output` |
| Spring | POST | `/api/pipelines/spring-discovery` | `repository`, `output` |
| DB2 semplice | POST | `/api/pipelines/db2-discovery` | `db2LookOrDdlDirectory`, `output` |
| DB2 catalogo | POST | `/api/pipelines/phase3/db2/catalog` | `mode`, `directory`, `output` |
| Lineage DB2 | POST | `/api/pipelines/db2-lineage` | `repository`, `output` |
| Call graph | POST | `/api/pipelines/call-graph` | `repository`, `output` |
| Flussi E2E | POST | `/api/pipelines/enterprise-e2e-flow` | `pipelineOutputDirectory`, `output` |
| Batch Neo4j | POST | `/api/pipelines/knowledge-graph` | `pipelineOutputDirectory`, `outputDirectory` |
| Caricamento Neo4j | POST | `/phase4/graph/load` | `graphDirectory` |
| Query Cypher | GET | `/phase4/graph/analytics` | nessuno |
| Estrazione AI | POST | `/api/pipelines/semantic-extraction` | `repository`, `outputDirectory`, `aiNodeUrl` |
| Catalogo AI | GET | `/api/pipelines/semantic-domains` | `repository` |
| Candidati AI | GET | `/api/pipelines/semantic-candidates` | `domain`, `module`, `packagePrefix`, `triageReason`, `sourceFile`, `methodName`, `line`, `offset`, `limit` |
| Output AI | GET | `/api/semantic-results` | `repository`, `domain`, `module`, `packagePrefix`, `q`, `offset`, `limit` |
| Job AI corrente | GET | `/api/pipelines/semantic-extraction/jobs/current` | nessuno |
| Avvio job AI | POST | `/api/pipelines/semantic-extraction/jobs` | parametri di semantic extraction |
| Stato job AI | GET | `/api/pipelines/semantic-extraction/jobs/{id}` | id job |
| Interruzione job AI | DELETE | `/api/pipelines/semantic-extraction/jobs/{id}` | id job |
| Business | POST | `/api/pipelines/business-discovery` | `pipelineOutputDirectory`, `output` |
| Modello agnostico | POST | `/api/pipelines/technology-agnostic-model` | `pipelineOutputDirectory`, `output` |
| DDD | POST | `/api/pipelines/modernization-ddd` | `pipelineOutputDirectory`, `outputDirectory` |
| Documentazione | POST | `/api/pipelines/documentation` | `pipelineOutputDirectory`, `outputDirectory` |
| Fatti frontend | GET | `/api/pipeline/facts` | `kind`, `limit` |
| Statistiche | GET | `/api/pipeline/stats` | nessuno |
| RAG | GET/POST | `/api/rag/query` | `q`/`query`, `limit` |

---

## 12. Risoluzione dei problemi

### Il frontend restituisce una pagina vuota o “No pipeline JSONL loaded”

Verificare:

```bash
curl -fsS http://localhost:8081/api/pipeline/stats
docker compose exec backend find /app/rag-output -name '*.jsonl' -type f
```

Controllare che le pipeline abbiano scritto esattamente nella directory configurata in `RAG_INPUT_DIRECTORY`.

### `Repository root is not a directory`

Il processo backend non vede il percorso:

1. verificare il mount nel servizio `backend`;
2. verificare con `docker compose exec backend ls ...`;
3. usare il percorso interno al contenitore, non il percorso del PC.

### PostgreSQL non è raggiungibile

```bash
pg_isready -h localhost -p 5432
systemctl status postgresql
```

PostgreSQL è un servizio locale, non un container. Il backend Docker usa
`jdbc:postgresql://host.docker.internal:5432/...` mentre i processi locali
usano `localhost`.

### Il caricamento Neo4j fallisce

Verificare che:

1. Neo4j sia avviato;
2. il batch contenga `neo4j-nodes.jsonl` e `neo4j-relationships.jsonl`;
3. la password nel backend coincida con `NEO4J_PASSWORD`.

### Le chiamate AI falliscono

Verificare connettività, modello disponibile e timeout:

```bash
curl -fsS "$AI_NODE_URL/v1/models"
docker compose exec backend sh -c 'echo "$AI_NODE_URL"'
```

Da un contenitore, `127.0.0.1` indica il contenitore stesso e non il nodo AI. Usare l'IP LAN o `host.docker.internal` quando appropriato.

### `401`, `502` o endpoint non trovato

Gli endpoint delle pipeline hanno il prefisso corretto `/api/pipelines`, al plurale. I fatti del frontend usano `/api/pipeline`, al singolare.

---

## 13. Limiti dell'implementazione corrente

Questi punti sono importanti per usare correttamente la piattaforma:

1. non esiste un endpoint HTTP per il caricamento/upload del progetto legacy;
2. il codice deve essere già presente nel filesystem visibile al backend;
3. `docker-compose.yml` non monta di default sorgenti legacy o directory di output: lo script Linux usa `compose.analysis.override.yml`;
4. il frontend avvia le pipeline tramite percorsi già visibili al backend, ma non effettua upload di file;
5. l'analizzatore Java AST `Java6AstParser` esiste nel modulo backend, ma il controller REST corrente non espone un endpoint dedicato al parsing Java;
6. il call graph e l'estrazione semantica analizzano comunque direttamente il codice Java;
7. la modalità DB2 `ONLINE_JDBC` è dichiarata ma non è operativa senza un `DataSource` DB2;
8. gli endpoint `/phase4/...` sono ora inoltrati anche dal frontend; gli endpoint `/phase5/...` restano da chiamare direttamente sulla porta backend `8081`;
9. i percorsi di output sono percorsi della JVM. Usare sempre percorsi assoluti per evitare dipendenze dalla directory di lavoro.

---

## 14. Checklist operativa

Prima di avviare un'analisi:

- [ ] JDK 25 o Docker disponibile;
- [ ] PostgreSQL avviato;
- [ ] Neo4j avviato se serve il graph loading;
- [ ] password locali configurate;
- [ ] sorgenti legacy visibili dal backend;
- [ ] output JSONL in una cartella comune;
- [ ] nodo AI raggiungibile se si esegue la semantica;
- [ ] endpoint di stato API operativo;
- [ ] directory sorgente non vuota;
- [ ] spazio disco sufficiente per JSONL, grafi e documentazione.

## 15. Installazione e avvio automatico

### Linux

Lo script `start-reverse-code.sh` verifica il sistema e installa automaticamente
Docker/Moby Engine, Node.js, PostgreSQL, pgvector e Docker Compose quando non
disponibili. Supporta sia il plugin `docker compose` sia il comando
`docker-compose`. PostgreSQL viene inizializzato come servizio locale; Docker
avvia backend, frontend e Neo4j e monta il repository sorgente nel percorso
`/input/legacy-app`.

Lo script riutilizza Docker e Compose già presenti e li installa solo se
mancano. Su sistemi APT installa pgvector per la versione di PostgreSQL rilevata.
Se `apt-get update` segnala
repository non validi o chiavi mancanti, correggere la configurazione APT e
installare le chiavi ufficiali prima di riprovare; non disabilitare la verifica
delle firme con `trusted=yes`.

```bash
chmod +x start-reverse-code.sh
./start-reverse-code.sh \
  /percorso/assoluto/repository-legacy \
  /percorso/assoluto/analysis-output
```

La directory dei risultati predefinita è `analysis-output/`. È possibile
impostarla come secondo argomento oppure tramite `OUTPUT_REPOSITORY`. Il nome
precedente `ANALYSIS_OUTPUT` resta accettato per retrocompatibilità:

```bash
OUTPUT_REPOSITORY=/percorso/output \
  ./start-reverse-code.sh /percorso/repository-legacy
```

Lo script termina correttamente solo dopo aver verificato che
`http://localhost:8081/api/system/status` sia raggiungibile.

### Reinizializzazione completa

Per azzerare tutti i risultati prima di ripetere l'analisi dei repository:

```bash
chmod +x reset-reverse-code.sh
./reset-reverse-code.sh /percorso/assoluto/analysis-output
```

Lo script richiede la conferma testuale `yes` e:

- elimina tutti i file `.jsonl` presenti nella directory output;
- elimina nodi e relazioni Neo4j a batch, evitando limiti di memoria della
  singola transazione;
- svuota tutte le tabelle applicative PostgreSQL, mantenendo schema, indici,
  vincoli, oggetti sequenza ed estensione `pgvector`; le identity vengono
  riportate al valore iniziale;
- riavvia il backend se era attivo.

I repository sorgente e le directory dei risultati non vengono rimossi. Per
un'esecuzione automatica non interattiva:

```bash
./reset-reverse-code.sh /percorso/assoluto/analysis-output --yes
```

Per l'esecuzione senza Docker, usare la variante che si collega al Neo4j locale
tramite `cypher-shell` (di default `bolt://localhost:7687`):

```bash
./reset-reverse-code-NODocker.sh /percorso/assoluto/analysis-output
```

Su Windows, con Neo4j e PostgreSQL locali avviati:

```powershell
.\reset-reverse-code-NODocker.ps1 "C:\percorso\analysis-output"
```

Passare `-Neo4jPassword` se la password Neo4j era stata specificata
all'avvio e non è presente nei file di configurazione; `-Yes` salta la conferma.
Lo script verifica se Neo4j risponde; se non è attivo e trova l'installazione
locale in `.runtime/`, avvia il server e attende che sia pronto. Se non riesce
ad avviarlo o la connessione è remota, mostra un errore esplicito.

La variante Bash richiede `psql` e `cypher-shell` nel `PATH`. La variante
PowerShell usa Java e il driver PostgreSQL JDBC già presente nella cache Maven,
senza richiedere `psql`; entrambe richiedono `cypher-shell`. Le configurazioni PostgreSQL e Neo4j sono lette da `backend/.env` su Windows.
Su Linux continuano a essere lette da `.env`. Se la configurazione contiene un
hostname Neo4j di Compose (`neo4j` o `host.docker.internal`), viene sostituito
con `localhost`. Fermare manualmente il backend locale prima del reset; lo script
non arresta né riavvia processi applicativi. Nessuna delle due varianti elimina
i file del database Neo4j: i nodi e le relazioni vengono cancellati tramite
Cypher, lasciando intatti i dati interni e lo schema del database.

La Executive Dashboard aggiorna le statistiche quando viene riaperta dopo
una pipeline. Il totale comprende i record JSONL con un tipo riconosciuto;
le evidenze sorgente sono calcolate sui primi 500 record. La prima lettura
può richiedere più tempo per artefatti di grandi dimensioni.

### Windows

Lo script PowerShell si collega a un server PostgreSQL già esistente, locale
oppure remoto; non installa, avvia o modifica il server, né crea utenti o
database. Il database deve essere già creato, avere pgvector installato e
abilitato, e l'utente configurato deve poter eseguire le migrazioni Flyway.
È richiesto `psql.exe` (PostgreSQL Command Line Tools) sul PATH. Verifica o
installa Java 25, Maven e Node.js, scarica Neo4j Community nel percorso
`.runtime/` e avvia backend, frontend e Neo4j come processi locali. Docker
Desktop non è necessario per questo avvio.

Eseguire PowerShell dalla radice del progetto:

```powershell
Copy-Item backend/.env.example backend/.env
notepad backend/.env
```

Impostare in `backend/.env` l'URL JDBC, l'utente e la password del server
PostgreSQL esistente:

```dotenv
POSTGRES_JDBC_URL=jdbc:postgresql://localhost:5432/legacy_discovery
POSTGRES_USER=legacy
POSTGRES_PASSWORD=password-applicazione
```

Poi avviare il launcher:

```powershell
.\start-reverse-code.ps1 `
  -SourceRepository "C:\legacy\repository" `
  -Neo4jPassword "password-neo4j"
```

Il launcher:

1. verifica la connessione al server PostgreSQL configurato e che pgvector sia
   abilitato nel database;
2. imposta la password iniziale di Neo4j;
3. compila backend e frontend solo se gli artefatti mancano o i sorgenti sono
   più recenti; reinstalla le dipendenze npm solo se mancano o i manifest sono
   cambiati;
4. avvia Neo4j, Spring Boot e Vite come processi locali;
5. attende la disponibilità dell'API.

Sono necessari `winget`, App Installer e i permessi richiesti dagli installer
dei pacchetti Java, Node.js e Neo4j. Per collegarsi a un server remoto o
modificare database e credenziali, aggiornare `POSTGRES_JDBC_URL`,
`POSTGRES_USER` e `POSTGRES_PASSWORD` in `backend/.env`, ad esempio:

```dotenv
POSTGRES_JDBC_URL=jdbc:postgresql://db.example.local:5432/legacy_discovery
POSTGRES_USER=legacy
POSTGRES_PASSWORD=password-applicazione
```

Neo4j conserva la password nel proprio database e `set-initial-password` viene
usato solo alla prima inizializzazione. Il launcher imposta la password quando
il database `system` non esiste ancora. Se il database Neo4j esiste già, passare
con `-Neo4jPassword` la password già configurata; cambiarla nell'avvio dello
script non modifica automaticamente le credenziali persistenti.

### Avviare le pipeline dal browser

Durante la navigazione fra le pagine, i campi e i filtri delle pagine già
visitate mantengono il loro stato fino alla ricarica o alla chiusura della
scheda. La versione dell'applicazione mostrata nella Executive Dashboard
proviene dal campo `version` di `legacy-platform-web/package.json`.

Il repository attivo viene selezionato una sola volta dalla barra superiore o
dal Pipeline Runner. La selezione viene propagata a dashboard, Source Explorer,
E2E Flow, Business Rules, DB2, EJB, Semantic Output, DDD, documentazione e RAG.
Il frontend rileva periodicamente i nuovi repository montati; cambiando
repository vengono cancellati i filtri e i risultati dipendenti dal repository
precedente.

La lingua dell'interfaccia può essere cambiata in ogni pagina dalla barra
superiore (`Italiano` / `English`). La preferenza viene conservata nella
sessione browser e si applica anche alle pagine già aperte. I cataloghi sono
separati in `legacy-platform-web/src/i18n/messages_it.json` e
`legacy-platform-web/src/i18n/messages_en.json`; le due risorse usano le
stesse chiavi per evitare traduzioni mancanti.

1. aprire `http://localhost:5173`;
2. selezionare **Pipeline Runner**;
3. inserire il percorso del repository visibile dal backend;
4. inserire la directory output;
5. nel pannello superiore usare **Esegui pipeline Nodo 1** per tutte le fasi
   locali/deterministiche;
6. nel pannello inferiore usare **Esegui estrazione semantica AI** dopo avere
   inserito l'URL del Nodo AI.

Le due azioni sono indipendenti: il Nodo 1 non chiama il Nodo AI e può essere
eseguito anche quando il secondo nodo è spento.

L'esecuzione semantica viene registrata sul backend come job server-side. Se si
esce dal Pipeline Runner e si rientra, la pagina interroga il job corrente e
riattiva automaticamente il blocco e l'avanzamento. Un secondo avvio restituisce
HTTP 409 finché il job è `QUEUED`, `RUNNING` o `CANCELLING`.

Il pulsante **Interrompi estrazione AI** imposta la cancellazione cooperativa:
il job si interrompe tra la scansione dei candidati, tra un'inferenza e la
successiva o durante una richiesta HTTP interrotta. Gli output già completati
restano disponibili.

Il pulsante **Carica domini e moduli** salva il catalogo in `sessionStorage`:
domini e moduli restano quindi disponibili durante la sessione di lavoro anche
cambiando pagina nell'applicazione o aggiornando il componente. Il catalogo non
viene riutilizzato automaticamente per un percorso repository diverso.

Con l'avvio Linux predefinito usare:

```text
Repository: /input/legacy-app
Output:     /app/rag-output
```

Con l'avvio Windows usare i percorsi locali assoluti indicati allo script.
La pagina mostra separatamente stato, errore e risposta di ogni fase.

### Comportamento delle pipeline ripetute

Le pipeline possono essere rieseguite sulla stessa directory:

- gli inventari e i fatti usano SHA-256 o checkpoint basati sul contenuto;
- gli output JSONL vengono rigenerati deterministicamente;
- il caricamento Neo4j usa `MERGE`;
- il loader Neo4j elabora i file in batch da 5.000 elementi senza caricare
  l'intero grafo in memoria;
- Nginx consente richieste pipeline fino a 3.600 secondi.

Se una fase viene avviata nuovamente, attendere che l'operazione precedente sia
terminata. Non chiudere né riavviare il backend durante il caricamento del
grafo.
