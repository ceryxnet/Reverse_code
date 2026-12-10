package com.enterprise.discovery.graph;

import java.util.List;
import java.util.Set;

public final class Neo4jConstraintCatalog {
    private static final Set<String> LABELS = Set.of(
            "ModuleEAR", "Package", "Class", "Interface", "Method", "JSP",
            "StrutsAction", "Servlet", "FormBean", "EJB", "SpringBean", "DAO", "SQLQuery",
            "DB2Table", "DB2Column", "DB2Procedure", "DB2Trigger", "E2EFlow",
            "BusinessRule", "BusinessProcess",
            "Screen", "EjbBean", "Db2Object", "SourceEvidence",
            "EndToEndFlow");
    private static final Set<String> LABELS_WITH_OBJECT_FUNCTIONS = Set.of(
            "ObjectFunction");

    private static final Set<String> RELATIONSHIPS = Set.of(
            "CONTAINS", "EXTENDS", "IMPLEMENTS", "CALLS", "ROUTES_TO",
            "BINDS_JNDI", "INJECTS", "EXECUTES_SQL", "READS_TABLE",
            "WRITES_TABLE", "CALLS_PROC", "TRIGGERS", "PART_OF_FLOW",
            "READS_OR_WRITES", "ACCESSES", "ACCESSES_DB2", "PROVENANCE",
            "TRIGGERS_FLOW", "INVOKES_EJB", "INVOKES_SPRING",
            "EXECUTES_METHOD", "IMPLEMENTED_BY", "RESOLVES_FUNCTION");

    private Neo4jConstraintCatalog() {
    }

    public static List<String> constraints() {
        return List.of(
                "CREATE CONSTRAINT moduleear_repo_key IF NOT EXISTS FOR (n:ModuleEAR) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT package_repo_key IF NOT EXISTS FOR (n:Package) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT class_repo_key IF NOT EXISTS FOR (n:Class) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT interface_repo_key IF NOT EXISTS FOR (n:Interface) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT method_repo_key IF NOT EXISTS FOR (n:Method) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT jsp_repo_key IF NOT EXISTS FOR (n:JSP) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT struts_action_repo_key IF NOT EXISTS FOR (n:StrutsAction) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT servlet_repo_key IF NOT EXISTS FOR (n:Servlet) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT formbean_repo_key IF NOT EXISTS FOR (n:FormBean) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT ejb_repo_key IF NOT EXISTS FOR (n:EJB) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT springbean_repo_key IF NOT EXISTS FOR (n:SpringBean) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT dao_repo_key IF NOT EXISTS FOR (n:DAO) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT sqlquery_repo_key IF NOT EXISTS FOR (n:SQLQuery) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT db2table_repo_key IF NOT EXISTS FOR (n:DB2Table) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT db2column_repo_key IF NOT EXISTS FOR (n:DB2Column) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT db2procedure_repo_key IF NOT EXISTS FOR (n:DB2Procedure) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT db2trigger_repo_key IF NOT EXISTS FOR (n:DB2Trigger) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT e2eflow_repo_key IF NOT EXISTS FOR (n:E2EFlow) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT businessrule_repo_key IF NOT EXISTS FOR (n:BusinessRule) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT businessprocess_repo_key IF NOT EXISTS FOR (n:BusinessProcess) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT screen_repo_key IF NOT EXISTS FOR (n:Screen) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT ejbbean_repo_key IF NOT EXISTS FOR (n:EjbBean) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT db2object_repo_key IF NOT EXISTS FOR (n:Db2Object) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT sourceevidence_repo_key IF NOT EXISTS FOR (n:SourceEvidence) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT endtoendflow_repo_key IF NOT EXISTS FOR (n:EndToEndFlow) REQUIRE (n.repository, n.key) IS UNIQUE",
                "CREATE CONSTRAINT objectfunction_repo_key IF NOT EXISTS FOR (n:ObjectFunction) REQUIRE (n.repository, n.key) IS UNIQUE");
    }

    public static List<String> legacyKeyConstraints() {
        return List.of(
                "DROP CONSTRAINT businessprocess_key IF EXISTS",
                "DROP CONSTRAINT businessrule_key IF EXISTS",
                "DROP CONSTRAINT class_key IF EXISTS",
                "DROP CONSTRAINT dao_key IF EXISTS",
                "DROP CONSTRAINT db2column_key IF EXISTS",
                "DROP CONSTRAINT db2object_key IF EXISTS",
                "DROP CONSTRAINT db2procedure_key IF EXISTS",
                "DROP CONSTRAINT db2table_key IF EXISTS",
                "DROP CONSTRAINT db2trigger_key IF EXISTS",
                "DROP CONSTRAINT e2eflow_key IF EXISTS",
                "DROP CONSTRAINT ejb_key IF EXISTS",
                "DROP CONSTRAINT ejbbean_key IF EXISTS",
                "DROP CONSTRAINT endtoendflow_key IF EXISTS",
                "DROP CONSTRAINT formbean_key IF EXISTS",
                "DROP CONSTRAINT interface_key IF EXISTS",
                "DROP CONSTRAINT jsp_key IF EXISTS",
                "DROP CONSTRAINT method_key IF EXISTS",
                "DROP CONSTRAINT moduleear_key IF EXISTS",
                "DROP CONSTRAINT objectfunction_key IF EXISTS",
                "DROP CONSTRAINT package_key IF EXISTS",
                "DROP CONSTRAINT screen_key IF EXISTS",
                "DROP CONSTRAINT servlet_key IF EXISTS",
                "DROP CONSTRAINT sourceevidence_key IF EXISTS",
                "DROP CONSTRAINT springbean_key IF EXISTS",
                "DROP CONSTRAINT sqlquery_key IF EXISTS",
                "DROP CONSTRAINT struts_action_key IF EXISTS",
                "DROP CONSTRAINT source_evidence_key IF EXISTS",
                "DROP CONSTRAINT db2_table_key IF EXISTS",
                "DROP CONSTRAINT action_key IF EXISTS",
                "DROP CONSTRAINT flow_key IF EXISTS",
                "DROP CONSTRAINT business_rule_key IF EXISTS",
                "DROP CONSTRAINT business_process_key IF EXISTS");
    }

    public static boolean allowedLabel(String label) {
        return LABELS.contains(label)
                || LABELS_WITH_OBJECT_FUNCTIONS.contains(label);
    }

    public static boolean allowedRelationship(String type) {
        return RELATIONSHIPS.contains(type);
    }
}
