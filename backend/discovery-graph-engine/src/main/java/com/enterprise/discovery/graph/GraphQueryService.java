package com.enterprise.discovery.graph;

import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Service
public final class GraphQueryService implements DisposableBean {
    private static final Set<String> LABELS = Set.of(
            "Package", "Class", "Method", "Screen", "StrutsAction",
            "EjbBean", "SpringBean", "DB2Table", "SourceEvidence",
            "EndToEndFlow", "BusinessRule", "BusinessProcess");

    private final Driver driver;

    public GraphQueryService(
            @Value("${NEO4J_URI:bolt://localhost:7687}") String uri,
            @Value("${NEO4J_USERNAME:neo4j}") String username,
            @Value("${NEO4J_PASSWORD:neo4j}") String password) {
        this.driver = GraphDatabase.driver(uri, AuthTokens.basic(username, password));
    }

    public Map<String, Object> summary() {
        try (var session = driver.session()) {
            return session.executeRead(tx -> {
                List<Map<String, Object>> labels = tx.run("""
                        MATCH (n)
                        RETURN labels(n)[0] AS label, count(*) AS count
                        ORDER BY count DESC
                        """).list(row -> Map.of(
                        "label", row.get("label").asString(),
                        "count", row.get("count").asLong()));
                List<Map<String, Object>> relationships = tx.run("""
                        MATCH ()-[r]->()
                        RETURN type(r) AS type, count(*) AS count
                        ORDER BY count DESC
                        """).list(row -> Map.of(
                        "type", row.get("type").asString(),
                        "count", row.get("count").asLong()));
                long nodes = labels.stream()
                        .mapToLong(row -> (long) row.get("count")).sum();
                long edges = relationships.stream()
                        .mapToLong(row -> (long) row.get("count")).sum();
                Map<String, Object> summary = new LinkedHashMap<>();
                summary.put("nodes", nodes);
                summary.put("relationships", edges);
                summary.put("labels", labels);
                summary.put("relationshipTypes", relationships);
                return summary;
            });
        }
    }

    public Map<String, Object> explore(String query, String label, int limit) {
        String safeLabel = LABELS.contains(label) ? ":" + label : "";
        int boundedLimit = Math.max(1, Math.min(limit, 30));
        Map<String, Object> parameters = Map.of(
                "query", query == null ? "" : query.trim().toLowerCase(),
                "limit", boundedLimit);
        String cypher = """
                MATCH (n%s)
                WHERE $query = ''
                   OR toLower(coalesce(n.key, '')) CONTAINS $query
                   OR toLower(coalesce(n.actionType, '')) CONTAINS $query
                   OR toLower(coalesce(n.sourceFile, '')) CONTAINS $query
                WITH n, size([(n)--()|1]) AS degree
                ORDER BY degree DESC, n.key
                LIMIT $limit
                OPTIONAL MATCH (n)-[r]-(m)
                WITH n, r, m
                ORDER BY CASE
                    WHEN type(r) IN ['TRIGGERS_FLOW', 'INVOKES_EJB',
                        'INVOKES_SPRING', 'EXECUTES_METHOD', 'ACCESSES_DB2'] THEN 0
                    WHEN type(r) = 'IMPLEMENTED_BY' THEN 1
                    WHEN type(r) = 'PROVENANCE' THEN 2
                    ELSE 3 END
                WITH n, collect({relationship:r, neighbor:m})[..8] AS connections
                RETURN n, connections
                """.formatted(safeLabel);
        return executeGraphQuery(cypher, parameters);
    }

    public Map<String, Object> neighborhood(String key, int limit) {
        int boundedLimit = Math.max(1, Math.min(limit, 30));
        return executeGraphQuery("""
                MATCH (n {key:$key})
                OPTIONAL MATCH (n)-[r]-(m)
                WITH n, r, m
                ORDER BY CASE
                    WHEN m:Class OR m:Method OR m:SourceEvidence THEN 0
                    WHEN m:StrutsAction OR m:EjbBean OR m:SpringBean THEN 1
                    WHEN m:DB2Table THEN 2
                    ELSE 3 END, type(r), m.key
                LIMIT $limit
                RETURN n, collect({relationship:r, neighbor:m}) AS connections
                """, Map.of("key", key, "limit", boundedLimit));
    }

    public Map<String, Object> shortestPath(String from, String to, int maxDepth) {
        int depth = Math.max(1, Math.min(maxDepth, 12));
        try (var session = driver.session()) {
            return session.executeRead(tx -> {
                var record = tx.run("""
                        MATCH (a {key:$from}), (b {key:$to})
                        MATCH path = shortestPath((a)-[*1..%d]-(b))
                        RETURN nodes(path) AS nodes, relationships(path) AS relationships
                        """.formatted(depth), Map.of("from", from, "to", to))
                        .stream().findFirst().orElse(null);
                if (record == null) return Map.of(
                        "nodes", List.of(), "relationships", List.of());
                Map<String, Object> result = new LinkedHashMap<>();
                result.put("nodes", record.get("nodes").asList(value ->
                        node(value.asNode())));
                result.put("relationships", record.get("relationships")
                        .asList(value -> edge(value.asRelationship())));
                return result;
            });
        }
    }

    private Map<String, Object> executeGraphQuery(String cypher,
                                                  Map<String, Object> parameters) {
        try (var session = driver.session()) {
            return session.executeRead(tx -> {
                Map<String, Map<String, Object>> nodes = new LinkedHashMap<>();
                Map<String, Map<String, Object>> edges = new LinkedHashMap<>();
                for (var row : tx.run(cypher, parameters).list()) {
                    var center = node(row.get("n").asNode());
                    nodes.put((String) center.get("id"), center);
                    for (var connection : row.get("connections").asList(value ->
                            value.asMap())) {
                        if (connection.get("relationship") == null
                                || connection.get("neighbor") == null) continue;
                        var relationship = ((org.neo4j.driver.types.Relationship)
                                connection.get("relationship"));
                        var neighbor = ((org.neo4j.driver.types.Node)
                                connection.get("neighbor"));
                        Map<String, Object> neighborView = node(neighbor);
                        nodes.put((String) neighborView.get("id"), neighborView);
                        Map<String, Object> edge = edge(relationship);
                        edges.put((String) edge.get("id"), edge);
                    }
                }
                return Map.of(
                        "nodes", new ArrayList<>(nodes.values()),
                        "relationships", new ArrayList<>(edges.values()));
            });
        }
    }

    private Map<String, Object> node(org.neo4j.driver.types.Node node) {
        Map<String, Object> properties = new LinkedHashMap<>(node.asMap());
        properties.remove("loadGeneration");
        return Map.of(
                "id", node.elementId(),
                "key", properties.getOrDefault("key", "").toString(),
                "label", node.labels().iterator().next(),
                "properties", properties);
    }

    private Map<String, Object> edge(org.neo4j.driver.types.Relationship relationship) {
        return Map.of(
                "id", relationship.elementId(),
                "source", relationship.startNodeElementId(),
                "target", relationship.endNodeElementId(),
                "type", relationship.type(),
                "properties", relationship.asMap());
    }

    @Override
    public void destroy() {
        driver.close();
    }
}
