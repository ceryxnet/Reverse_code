# Legacy Discovery & Knowledge Extraction Platform

This repository contains the Node 1 backend, React frontend and distributed
integration for discovering a Java 6 / Struts / EJB / Spring / IBM DB2 enterprise
application.

## Node 2 - AI Worker

On the LAN host running llama.cpp or Ollama:

```bash
AI_NODE_URL=http://host.docker.internal:11434
curl -fsS "$AI_NODE_URL/v1/models"
```

Recommended Qwen models:

- `qwen2.5-coder:7b-instruct`
- `qwen2.5-coder:14b-instruct`

Recommended embedding model: `bge-m3`.

## Node 1 - Docker

```bash
cp .env.example .env
./start-reverse-code.sh \
  /percorso/assoluto/repository-legacy \
  /percorso/assoluto/analysis-output
```

The Linux launcher installs/configures PostgreSQL and pgvector locally. On
Windows, the PowerShell launcher connects to an existing PostgreSQL server
(local or remote) with pgvector and starts the backend, frontend and Neo4j
locally. Configure the connection in `backend/.env`, copying
`backend/.env.example` as a starting point.
To start the Linux containers after the local database is already configured:

```bash
docker compose up -d neo4j
docker compose up -d --build backend frontend
docker compose ps
```

Endpoints:

- Frontend: `http://localhost:5173`
- Backend: `http://localhost:8081`
- Neo4j browser: `http://localhost:7474`
- PostgreSQL: `localhost:5432`

## Run the 15 pipelines

The backend REST runners are available under `/call-graph`,
`/enterprise-e2e-flow`, `/knowledge-graph`, `/semantic-extraction`,
`/business-discovery`, `/technology-agnostic-model`, `/modernization-ddd`
and the phase-specific pipeline endpoints.

Run source discovery first, then parsing, framework, DB2, graph, semantic,
business, modernization and documentation. Pipelines use SHA-256 checkpoints
and can be resumed.

## Local development

Backend:

```bash
cd backend
mvn clean test
```

Frontend:

```bash
cd legacy-platform-web
npm ci
npm run build
npm run dev
```

All runtime content is local or LAN-only. No CDN fonts or external scripts are
required.
