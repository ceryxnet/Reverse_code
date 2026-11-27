package com.enterprise.discovery.graph;

import java.util.LinkedHashMap;
import java.util.Map;

public final class CypherAnalyticsCatalog {
    private CypherAnalyticsCatalog() {
    }

    public static Map<String, String> queries() {
        Map<String, String> queries = new LinkedHashMap<>();
        queries.put("impact-table-to-jsp",
                """
                MATCH (table:DB2Table {key: $tableKey})<-[:READS_TABLE|WRITES_TABLE]-(
                    method:Method)-[:CALLS*0..8]->(action:StrutsAction)
                OPTIONAL MATCH (jsp:JSP)-[:ROUTES_TO]->(action)
                RETURN DISTINCT jsp.key AS jsp, action.key AS action
                """);
        queries.put("cross-ear-coupling",
                """
                MATCH (a:ModuleEAR)-[:CONTAINS]->(:Class)-[:CALLS]->(:Class)<-[:CONTAINS]-(b:ModuleEAR)
                WHERE elementId(a) <> elementId(b)
                RETURN a.key AS sourceEar, b.key AS targetEar, count(*) AS couplings
                """);
        queries.put("hotspot-methods",
                """
                MATCH (m:Method)
                OPTIONAL MATCH (caller)-[:CALLS]->(m)
                OPTIONAL MATCH (m)-[:CALLS]->(callee)
                RETURN m.key AS method,
                       count(DISTINCT caller) AS fanIn,
                       count(DISTINCT callee) AS fanOut
                ORDER BY fanIn + fanOut DESC
                LIMIT 50
                """);
        return queries;
    }
}
