# Legacy Discovery & Knowledge Extraction Platform

## Scope

This repository provides the Node 1 control plane and pipeline platform for discovery of a mixed Java 6 / EJB / Struts / Spring / IBM DB2 enterprise system. All components are offline and can run in a distributed two-node LAN topology.

## Two-node deployment

```mermaid
flowchart LR
    subgraph N1["Node 1 - Core and Data"]
        UI["React + Vite + TypeScript"]
        API["Java 21 / Spring Boot 3 API"]
        ORCH["Pipeline Orchestrator"]
        PARSER["Streaming Parser Workers"]
        PG["PostgreSQL 16 + pgvector"]
        NEO["Neo4j Community"]
        API --> ORCH --> PARSER
        ORCH --> PG
        ORCH --> NEO
        UI --> API
    end

    subgraph N2["Node 2 - AI Worker"]
        LLM["llama.cpp / Ollama"]
        EMB["Embedding + Reranking"]
    end

    PARSER -->|"LAN HTTP, bounded retry + circuit breaker"| LLM
    PARSER -->|"Embedding/reranking requests"| EMB
    LLM -->|"JSON response"| PARSER
    EMB -->|"Vectors/ranks"| PARSER
```

## Data flow

```mermaid
flowchart TD
    SRC["Source inventory"] --> DISC["SHA-256 discovery"]
    DISC --> PARSE["AST / XML / SQL parsing"]
    PARSE --> META["PostgreSQL metadata"]
    PARSE --> LINE["Call graph + DB2 lineage"]
    LINE --> GRAPH["Neo4j property graph"]
    LINE --> TRIAGE["Deterministic business triage"]
    TRIAGE --> AI["Node 2 inference"]
    AI --> CACHE["Prompt/response cache"]
    CACHE --> RULES["Business rules and capabilities"]
    RULES --> MODEL["Technology-agnostic model"]
    META --> RAG["Hybrid RAG"]
    GRAPH --> RAG
    RAG --> DOC["Docs + diagrams"]
```

## Technology decisions

| Area | Choice | Alternatives considered | Rationale |
|---|---|---|---|
| Java orchestration | Java 21, Spring Boot 3 | Quarkus, Micronaut | Mature ecosystem, strong operational tooling, virtual threads/JVM 21 performance |
| Java 6 parser | JavaParser 3.26.4 initial implementation | Eclipse JDT, Spoon | JavaParser provides stable AST traversal and bounded one-file parsing; the final parser remains subject to a real-corpus benchmark against JDT and Spoon |
| SQL extraction | Custom DB2 parser + JDBC catalog | Generic ANTLR grammar only | Static parsing plus `SYSCAT.*` provides metadata and offline dump/DLL coverage |
| Call graph | AST plus EAR bytecode/composition | WALA/SootUp/OPAL standalone | A combined approach covers source and unresolved legacy bytecode without committing to one brittle engine |
| Operational metadata | PostgreSQL 16 | Files only | Durable checkpoints, incremental state, BM25/full text, JSON and vectors |
| Vector search | pgvector | External vector database | Keeps embeddings, chunks, citations and caches colocated on Node 1 |
| Knowledge graph | Neo4j Community | PostgreSQL-only graph | Optimized traversal and Cypher make E2E and context maps navigable |
| AI inference | llama.cpp/Ollama on Node 2 | Inference on Node 1 | Keeps Node 1 storage/parsing stable and avoids Node 1 memory pressure |
| Embeddings | Embedding/reranking service on Node 2 | Embeddings on Node 1 | Offloads CPU and avoids competing with PostgreSQL/Neo4j |

## Memory and throughput

- Parser worker JVM: `-Xmx10g`.
- PostgreSQL target: 8 GB; Neo4j target: 8 GB.
- Leave capacity for OS cache and Java workers on Node 1.
- P-core/E-core workloads may be isolated through JVM affinity/process settings on Windows 11.
- Process source inventory and extraction as streaming JSONL or database batches.
- Discovery keys use SHA-256 for content, prompt cache, incremental state, and restart checkpoints.

## Neo4j vs PostgreSQL + pgvector

PostgreSQL stores authoritative pipeline state, source metadata, SQL lineage, chunks, embeddings and AI cache. Neo4j stores navigable typed relationships and is the primary graph traversal store. Graph facts also retain PostgreSQL IDs and source provenance.

## Java parser benchmark

The initial benchmark must parse representative Java 6 constructs and return AST, annotations, imports, signatures and reflection calls. Acceptance is based on parsing success, memory, throughput, AST fidelity and support for legacy syntax—not feature count alone.

## SQL parser benchmark

The DB2 parser benchmark must cover catalog discovery, DDL SQL PL, CRUD lineage, dynamic construction, `CALL`, `WITH UR`, `FETCH FIRST N ROWS ONLY`, `MERGE`, `VALUES`, and unresolved placeholders. DB2-dialect correctness takes precedence over generic SQL compatibility.

## Call graph benchmark

The call graph benchmark compares WALA, SootUp and OPAL using real EAR/JAR contents plus representative source. It must cover cross-EAR JNDI resolution, Spring wiring, EJB calls, bytecode-only dependencies and false-positive/negative analysis.

## AI model evaluation

| Model | Format | Approximate size | Intended role | Evaluation criteria |
|---|---|---:|---|---|
| Qwen2.5-Coder-14B-Instruct | Q4_K_M | ~9-10 GB | Primary quality candidate | Rule fidelity, hallucination rate, citations, CPU speed |
| Qwen2.5-Coder-7B-Instruct | Q5_K_M | ~5-6 GB | Fast triage candidate | Latency, throughput, modest reasoning quality |
| DeepSeek-Coder-V2-Lite | Quantized dense/MoE candidate | Candidate dependent | Specialized code review alternative | Sparse activation efficiency, quality, runtime fit |

The 32 GB RAM Node 2 target reserves memory for KV cache/context and OS. Final model selection is evidence-based: prompt latency, tokens/second, RAM peak, business-rule precision and evidence completeness.

## Base module layout

- `legacy-platform-common`: shared immutable models and SHA-256 utilities
- `legacy-platform-pipeline`: pipeline contracts, checkpoints and orchestration
- `legacy-platform-api`: Spring Boot REST API and application bootstrap
- `legacy-platform-web`: React workspace placeholder and future frontend build
