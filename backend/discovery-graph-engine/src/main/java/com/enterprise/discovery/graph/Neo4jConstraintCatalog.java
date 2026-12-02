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

    private static final Set<String> RELATIONSHIPS = Set.of(
            "CONTAINS", "EXTENDS", "IMPLEMENTS", "CALLS", "ROUTES_TO",
            "BINDS_JNDI", "INJECTS", "EXECUTES_SQL", "READS_TABLE",
            "WRITES_TABLE", "CALLS_PROC", "TRIGGERS", "PART_OF_FLOW",
            "READS_OR_WRITES", "ACCESSES", "ACCESSES_DB2", "PROVENANCE",
            "TRIGGERS_FLOW", "INVOKES_EJB", "INVOKES_SPRING",
            "EXECUTES_METHOD", "IMPLEMENTED_BY");

    private Neo4jConstraintCatalog() {
    }

    public static List<String> constraints() {
        return List.of(
                "CREATE CONSTRAINT moduleear_key IF NOT EXISTS FOR (n:ModuleEAR) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT package_key IF NOT EXISTS FOR (n:Package) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT class_key IF NOT EXISTS FOR (n:Class) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT interface_key IF NOT EXISTS FOR (n:Interface) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT method_key IF NOT EXISTS FOR (n:Method) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT jsp_key IF NOT EXISTS FOR (n:JSP) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT struts_action_key IF NOT EXISTS FOR (n:StrutsAction) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT servlet_key IF NOT EXISTS FOR (n:Servlet) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT formbean_key IF NOT EXISTS FOR (n:FormBean) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT ejb_key IF NOT EXISTS FOR (n:EJB) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT springbean_key IF NOT EXISTS FOR (n:SpringBean) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT dao_key IF NOT EXISTS FOR (n:DAO) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT sqlquery_key IF NOT EXISTS FOR (n:SQLQuery) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT db2table_key IF NOT EXISTS FOR (n:DB2Table) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT db2column_key IF NOT EXISTS FOR (n:DB2Column) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT db2procedure_key IF NOT EXISTS FOR (n:DB2Procedure) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT db2trigger_key IF NOT EXISTS FOR (n:DB2Trigger) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT e2eflow_key IF NOT EXISTS FOR (n:E2EFlow) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT businessrule_key IF NOT EXISTS FOR (n:BusinessRule) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT businessprocess_key IF NOT EXISTS FOR (n:BusinessProcess) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT screen_key IF NOT EXISTS FOR (n:Screen) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT ejbbean_key IF NOT EXISTS FOR (n:EjbBean) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT db2object_key IF NOT EXISTS FOR (n:Db2Object) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT sourceevidence_key IF NOT EXISTS FOR (n:SourceEvidence) REQUIRE n.key IS UNIQUE",
                "CREATE CONSTRAINT endtoendflow_key IF NOT EXISTS FOR (n:EndToEndFlow) REQUIRE n.key IS UNIQUE");
    }

    public static boolean allowedLabel(String label) {
        return LABELS.contains(label);
    }

    public static boolean allowedRelationship(String type) {
        return RELATIONSHIPS.contains(type);
    }
}
