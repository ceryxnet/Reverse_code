# Implementation Roadmap

## Phase 0 - Architecture and repository setup

- [x] Create architecture and repository conventions
- [x] Create base Maven multi-module build
- [x] Add Node 1/Node 2 environment configuration
- [x] Add PostgreSQL + pgvector / Neo4j Compose topology
- [x] Run base Maven build and tests
- [x] Upgrade runtime, compilation target and Spring Boot to Java 25-compatible
  versions; retain Java 6 parser compatibility as parser-only

---

## Pipeline 1 - Source Discovery

- **Input:** Java/JSP/XML/SQL/DDL/EAR/WAR/JAR inventory
- **Output:** PostgreSQL `source_files`, JSONL inventory, pipeline checkpoints
- **Metrics:** Files, LOC, language counts, SHA-256 changes, EAR structure, cyclomatic-complexity baseline
- **Completion:** 100% inventory coverage; unchanged rerun yields no changed work; 13 EAR domains identified
- **Verification:** Unit tests for SHA-256, binary/source classification, LOC and incremental restart
- [x] Streaming file inventory implemented
- [x] SHA-256 and incremental checkpoint resume implemented
- [x] Java/JSP/XML/SQL/DDL/EAR/WAR/JAR classification implemented
- [x] LOC and Java complexity baseline implemented
- [x] JSONL and CLI runner implemented
- [x] Unit tests for classification, changes and incremental reruns pass
- [x] Fase 1 `backend/` Maven multi-module scaffold created
- [x] PostgreSQL/Flyway `source_files` and `java_ast_artifacts` schema added
- [x] `Files.walkFileTree` scanner added with 1,000-record batch persistence
- [x] NEW/MODIFIED/UNCHANGED/DELETED incremental status implemented
- [x] Front-End EAR vs 12 Back-End EAR module tagging implemented
- [x] `repository_inventory_summary.json` export implemented

## Pipeline 2 - Source Parsing

- **Input:** Discovered Java sources and class files
- **Output:** JSONL AST facts, symbols, imports, annotations, reflection calls
- **Metrics:** Parse success rate, syntax failures, types/methods/annotations/reflection findings
- **Completion:** JDT/JavaParser/Spoon benchmark completed; Java 6 syntax accepted
- **Verification:** Fixtures covering generics, enums, inner classes, reflection and Java 6 syntax
- [x] JavaParser 3.26.4 selected as initial syntax parser
- [x] Java 7 language-level configuration exercises Java 6-compatible constructs
- [x] Package/import/type/method/annotation extraction implemented
- [x] Reflection call detection implemented
- [x] Per-file SHA-256 checkpoint and JSONL output implemented
- [x] Unit tests for Java 6 fixtures, incremental reruns and parse failures pass
- [x] Fase 1 Java 6 AST parser batch implementation added
- [x] Inner classes, fields, exceptions and McCabe complexity extraction added
- [x] Deterministic getter/setter/constructor/DB/reflection triage added
- [x] 500-file batch JSONL processing and explicit batch cleanup added
- [x] Java 6 legacy, reflection and triage JUnit 5 fixtures pass

## Pipeline 3 - Struts & Web Discovery

- **Input:** Struts XML, tiles, validation XML, JSP, tag classes
- **Output:** Screen Map, navigation, forms, validation and UI action lineage
- **Metrics:** Actions/forms/screens/tags mapped; unresolved forwarding
- **Completion:** Config and JSP navigation relationships traceable
- **Verification:** XML/JSP fixtures and end-to-end navigation tests
- [x] Secure DOM parsing for Struts, Tiles and validation XML
- [x] Struts action, forward, form-bean and Tile extraction
- [x] JSP title, custom tags, forms, actions and scriptlets
- [x] SHA-256 checkpoint and durable JSONL reruns
- [x] Unit tests for XML/JSP fixtures, reruns and malformed XML
- [x] Fase 2 `discovery-parser-frameworks` module added
- [x] Struts 1.4 form-beans, DynaActionForm, Dispatch/Lookup actions, global/local forwards and validation extracted
- [x] JSP navigation, HTML/Struts forms, links, jsp:include, tiles:insert and scriptlets indexed
- [x] `struts_discovery.jsonl` and screen/navigation JSONL facts generated
- [x] Backend Fase 2 secure XML/JSP parser added under `backend/discovery-parser-java`
- [x] Struts actions, forwards and validation output generated as JSONL
- [x] Servlet discovery added for `web.xml`, servlet classes and `@WebServlet`
- [x] Servlet URL mappings and lifecycle methods joined to service/DB2 E2E flows
- [x] Servlet presentation entries modeled in Neo4j and identified in the E2E UI
- [x] Pipeline Runner discovers mounted first-level repositories and isolates output
  as `<repository>_DISCOVER`
- [x] Source Explorer inventories and previews are isolated by repository
- [x] E2E object-function search traces Struts/Servlet entries to Bric createRowSet
  using JavaParser AST and resolves ObjectFunctionConfig XML keys

## Pipeline 4 - EJB & JNDI Discovery

- **Input:** EJB descriptors, bindings, EJB interfaces/classes
- **Output:** EJB/ JNDI graph and cross-EAR bindings
- **Metrics:** Beans, homes/remotes/locals, resolved/unresolved bindings
- **Completion:** Front-end calls resolve across all 12 back-end EARs
- **Verification:** EJB 2.1/3.1 and vendor binding fixtures
- [x] EJB 2.1 session/entity and interface extraction
- [x] EJB 3 Stateless/Stateful/Singleton/MessageDriven annotation discovery
- [x] IBM/vendor XMI binding extraction
- [x] JNDI lookup and `@EJB` injection discovery
- [x] SHA-256 checkpoint and JSONL output
- [x] Unit tests for EJB 2.1/3.1, bindings, reruns and malformed XML
- [x] EJB 2.1 session/entity/MDB descriptors, vendor bindings and WebSphere JNDI binding resolved
- [x] Cross-EAR lookup resolution includes Java constants and PortableRemoteObject/InitialContext patterns
- [x] `ejb_discovery.jsonl` and JNDI resolution facts generated
- [x] Backend Fase 2 EJB 2.1 descriptor, EJB 3 annotation and JNDI parser added
- [x] Cross-EAR JNDI binding resolution and unresolved lookup output implemented

## Pipeline 5 - Spring Discovery

- **Input:** XML contexts, annotations, transaction configuration
- **Output:** Bean wiring, AOP and transaction-boundary graph
- **Metrics:** Beans, wires, transactions, unresolved dependencies
- **Completion:** XML and annotation wiring reconciled
- **Verification:** Spring 4.1-compatible fixture contexts
- [x] Secure Spring XML context parsing
- [x] Bean, constructor/property/ref wiring discovery
- [x] XML tx advice and tx attribute extraction
- [x] Java `@Transactional`, stereotype and AOP annotation discovery
- [x] SHA-256 checkpoint and JSONL output
- [x] Unit tests for XML/Java, unresolved refs, reruns and malformed XML
- [x] Spring 4.1 XML bean/ref/jee:jndi-lookup, annotation injection and transactional/AOP facts added
- [x] Interface-to-concrete bean wiring and unresolved Spring wire detection implemented
- [x] `spring_discovery.jsonl` and Spring proxy facts generated
- [x] Backend Fase 2 Spring XML bean/ref and Java transaction parser added
- [x] Spring transaction boundaries and AOP facts generated as JSONL

## Pipeline 6 - IBM DB2 & SQL PL Discovery

- **Input:** JDBC/catalog or `db2look` dump
- **Output:** DB2 catalog model and SQL PL objects
- **Metrics:** Tables/views/aliases/triggers/procedures/functions with parse status
- **Completion:** Offline and live catalog modes produce compatible normalized metadata
- **Verification:** DB2 catalog and SQL PL fixtures
- [x] Offline db2look DDL parsing for tables, views, aliases, triggers, indexes
- [x] SQL PL procedure/function extraction
- [x] Column and basic primary-key/default metadata extraction
- [x] Live SYSCAT.* JDBC catalog reader implemented
- [x] SHA-256 checkpoint and JSONL output
- [x] Unit tests for DB2 objects, reruns and columns
- [x] Fase 3 backend SQL PL/DB2 offline and `SYSCAT.*` catalog model added
- [x] Fase 3 extended StringBuilder/StringBuffer reconstruction and CRUD Matrix JSONL added
- [x] DB2 catalog/offline schema V7 CRUD Matrix relation added

## Pipeline 7 - DB2 SQL & Data Lineage

- **Input:** JDBC source and SQL text
- **Output:** Query model, CRUD matrix, table/column lineage
- **Metrics:** Static/dynamic query coverage; unresolved tables/columns
- **Completion:** Dynamic construction and DB2-specific constructs handled
- **Verification:** Query fixtures for Statement, PreparedStatement, CallableStatement and SQL PL calls
- [x] Java/JDBC static and dynamic SQL extraction
- [x] Statement, PreparedStatement and CallableStatement classification
- [x] DB2 WITH UR, FETCH FIRST, MERGE, VALUES and CALL detection
- [x] Table, column, stored procedure and CRUD lineage facts
- [x] SHA-256 checkpoint and JSONL output
- [x] Unit tests for static/dynamic SQL, DB2 constructs and reruns
- [x] Fase 3 backend Java/JDBC lineage parser added
- [x] CRUD matrix, dynamic SQL, DB2 feature and stored-procedure facts implemented
- [x] Fase 3 completed and verified: DB2 catalog/SQL PL and dynamic SQL lineage tests pass in the complete Maven reactor

## Pipeline 8 - Call Graph & Dependency Analysis

- **Input:** Source, EAR/WAR/JAR bytecode
- **Output:** Call graph, cycles, dead-code candidates
- **Metrics:** Resolved calls, ambiguity, cycles, candidates
- **Completion:** WALA/SootUp/OPAL benchmark and hybrid selected
- **Verification:** Cross-module fixture call graph
- [x] Java AST method/call extraction
- [x] JAR/WAR `.class` bytecode extraction with ASM
- [x] Resolved/unresolved edge classification
- [x] Circular-call and uncalled-method candidates
- [x] SHA-256 checkpoint and durable JSONL output
- [x] Unit tests for source cycle, JAR bytecode and rerun checkpoint
- [x] Fase 3 backend AST/ASM call-edge parser added
- [x] Source and JAR/WAR/EAR bytecode edge facts implemented
- [x] Cycle and dead-code candidate metrics added

## Pipeline 9 - Enterprise End-to-End Flow

- **Input:** Web, EJB, Spring, DAO and DB2 lineage outputs
- **Output:** Correlated E2E flows and transaction propagations
- **Metrics:** JSP-to-table/store-procedure flow coverage
- **Completion:** Every resolved flow includes source and physical provenance
- **Verification:** Vertical flow integration fixtures
- [x] Correlation of JSP/Struts action facts
- [x] Correlation of EJB, Spring bean and transaction facts
- [x] Correlation to DB2 query, table and DAO method lineage
- [x] Source-reference and unresolved-step provenance
- [x] Input-content checkpoint and JSONL flow output
- [x] Unit tests for vertical flow, reruns and missing artifacts
- [x] Fase 4 backend E2E correlator added for Web/Struts, EJB/Spring and DB2 lineage

## Pipeline 10 - Knowledge Graph

- **Input:** Normalized discovery and lineage facts
- **Output:** Neo4j batch graph
- **Metrics:** Nodes/relationships, constraints/indexes, ingest throughput
- **Completion:** Idempotent rerun creates no duplicate entities
- **Verification:** Constraints, MERGE counts and graph traversal tests
- [x] Deterministic node and relationship model
- [x] JSONL node/relationship batch artifacts
- [x] Cypher constraints and indexes for identity keys
- [x] MERGE-based Neo4j batch with provenance relationships
- [x] Input-content checkpoint for incremental reruns
- [x] Unit tests for deduplicated graph output and rerun checkpoint
- [x] Fase 4 backend Neo4j node/relationship/Cypher batch builder added
- [x] Fase 4 completata: modulo Neo4j Bolt, vincoli, loader UNWIND da 5000 elementi e catalogo query Cypher analitiche

## Pipeline 11 - Semantic Extraction

- **Input:** Triage-approved methods/classes/services/flows
- **Output:** Cached business findings and confidence evidence
- **Metrics:** Latency, cache hit rate, circuit-breaker events, rule precision
- **Completion:** Bottom-up extraction and model comparison completed
- **Verification:** Prompt fixtures, cache tests, retry/circuit-breaker tests
- [x] Deterministic getter/setter/DTO/logger triage
- [x] Complexity/DB/annotation business candidate scoring
- [x] Bounded prompt payload construction with source citations
- [x] Ollama-compatible HTTP inference with retries/backoff
- [x] Prompt+model SHA-256 JSONL response cache
- [x] Circuit breaker and unit tests for cache/retry/failure
- [x] Semantic catalog by domain/module/package/triage/source/method
- [x] Independent scoped executions with offset/limit and shared cache
- [x] Operator UI for domain, module and single-method AI runs

## Pipeline 12 - Business Discovery

- **Input:** Semantic findings and E2E flows
- **Output:** Functional areas, capabilities, use cases and process catalog
- **Metrics:** Areas/capabilities/use cases and evidence coverage
- **Completion:** Duplicate concepts consolidated and actors/rules linked
- **Verification:** Aggregation and deduplication tests
- [x] Functional area inference from semantic and flow evidence
- [x] Business capability, use-case and process aggregation
- [x] Business-rule extraction and deduplicated actors/rules
- [x] Evidence-link consolidation
- [x] Input SHA-256 checkpoint and JSONL business catalog
- [x] Unit tests for aggregation, deduplication and rerun checkpoint
- [x] Fase 4 backend business concept aggregator added for areas, capabilities, use cases and processes

## Pipeline 13 - Technology-Agnostic Model

- **Input:** Business discovery catalog
- **Output:** Pure services, processes, rules, actors, entities, events, commands, policies
- **Metrics:** Technological-term leakage and bidirectional-link coverage
- **Completion:** Zero Java/DB2 framework dependencies in the pure model
- **Verification:** Leakage scans and bidirectional provenance tests
- [x] Technology-neutral Service, Process, Rule, Actor and Entity concepts
- [x] Domain Event, Command and Policy extraction
- [x] Legacy/Java/DB2 term stripping and leakage scan
- [x] Bidirectional evidence/legacy link provenance
- [x] Content checkpoint and JSONL technology-agnostic catalog
- [x] Unit tests for leakage, concepts, provenance and reruns
- [x] Fase 5 backend technology-agnostic model builder added
- [x] Legacy leakage filtering and bidirectional evidence links implemented
- [x] Fase 5 completed and verified: distributed AI orchestrator, PostgreSQL cache, retry/circuit breaker and anti-leakage validation added
- [x] Fase 5 backend technology-agnostic model builder added
- [x] Legacy leakage filtering and bidirectional evidence links implemented

## Pipeline 14 - Modernization & DDD Discovery

- **Input:** Technology-neutral model and EAR context
- **Output:** Bounded contexts, aggregates, domain events, context map and candidate services
- **Metrics:** Context boundaries, coupling, API draft coverage
- **Completion:** Candidate services and OpenAPI/AsyncAPI drafts traceable
- **Verification:** Boundary and contract fixture tests
- [x] Bounded-context and aggregate inference
- [x] Domain event, command and context-map extraction
- [x] Candidate service classification
- [x] OpenAPI 3.1 and AsyncAPI 3 draft generation
- [x] Evidence/legacy links preserved per DDD fact
- [x] Unit tests for contexts, events, drafts and reruns
- [x] Fase 5 backend DDD/modernization builder added
- [x] Bounded contexts, aggregates, events, context map and API contracts implemented
- [x] Fase 5 backend DDD/modernization builder added
- [x] Bounded contexts, aggregates, events, context map and API contracts implemented

## Pipeline 15 - Document & Diagram Generation

- **Input:** All discovery and business outputs
- **Output:** Markdown, AsciiDoc, static HTML, Mermaid, PlantUML, Draw.io and OpenAPI
- **Metrics:** Generated artifacts, broken links, missing citations
- **Completion:** Navigable documentation builds offline
- **Verification:** Link checking and snapshot rendering tests
- [x] Markdown navigation and executive/source/rule/lineage/flow views
- [x] AsciiDoc architecture document
- [x] Static HTML navigation
- [x] Mermaid and PlantUML diagrams
- [x] Draw.io XML overview
- [x] OpenAPI/AsyncAPI artifact copying
- [x] Broken-link and missing-citation validation
- [x] Unit tests for generated artifacts and rerun checkpoint
- [x] Fase 5 backend documentation generator added
- [x] Markdown, AsciiDoc, HTML, Mermaid, PlantUML and Draw.io artifacts implemented
- [x] Fase 5 backend documentation generator added
- [x] Markdown, AsciiDoc, HTML, Mermaid, PlantUML and Draw.io artifacts implemented

## Frontend and RAG

- [x] Executive Dashboard
- [x] Source Explorer
- [x] Knowledge Graph Explorer
- [x] E2E Flow Viewer
- [x] Business Rule Catalog
- [x] DB2 Data Lineage Explorer
- [x] Natural Language RAG Chat
- [x] Hybrid GraphRAG retrieval
- [x] Mandatory source citations
- [x] Backend `/api/pipeline/facts` and `/api/pipeline/stats` views
- [x] Backend `/api/rag/query` BM25 retrieval with citations
- [x] Backend CORS configuration for Vite 127.0.0.1/localhost
- [x] React proxy configured for backend port 8081
- [x] Offline BM25 JSONL RAG REST endpoint
- [x] Source, Java, DB2 and business-rule citations
- [x] SourceRefs/physicalObject graph expansion seeds
- [x] Unit tests for matches, no-match and invalid input
- [x] Final backend integration test for Source Discovery REST rerun
- [x] Spring Boot H2 test profile for offline API validation
- [x] `/api/system/status` readiness endpoint
- [x] PostgreSQL and Neo4j deployment targets retained in Compose
- [x] Fase 6 completed: dedicated documentation/RAG modules, offline React UI, Docker deployment and operational README verified
- [x] Fasi 0-6 complete
