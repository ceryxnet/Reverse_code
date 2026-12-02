-- Svuota i dati applicativi di Reverse_code mantenendo schema e storico Flyway.
-- Verificare di essere collegati al database corretto prima di eseguire.
-- Non elimina i dati di Neo4j né i file JSONL di output.

BEGIN;

TRUNCATE TABLE
    public.source_files,
    public.java_ast_artifacts,
    public.struts_actions,
    public.web_validation_rules,
    public.ejb_bindings,
    public.spring_beans,
    public.db2_objects,
    public.db2_columns,
    public.db2_query_lineage,
    public.java_call_edges,
    public.enterprise_flows,
    public.semantic_findings,
    public.ai_response_cache,
    public.business_concepts,
    public.agnostic_concepts,
    public.bounded_contexts,
    public.modernization_contracts,
    public.struts_form_beans,
    public.struts_navigation_edges,
    public.ejb_resolutions,
    public.spring_wiring_edges,
    public.db2_crud_matrix,
    public.graph_ingest_checkpoints,
    public.llm_response_cache,
    public.agnostic_to_legacy_trace,
    public.process_catalog,
    public.rag_chunks
RESTART IDENTITY;

COMMIT;
