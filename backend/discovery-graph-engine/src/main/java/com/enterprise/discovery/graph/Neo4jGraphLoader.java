package com.enterprise.discovery.graph;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.neo4j.driver.AuthTokens;
import org.neo4j.driver.Driver;
import org.neo4j.driver.GraphDatabase;
import org.neo4j.driver.Session;

import java.io.BufferedReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.security.MessageDigest;
import java.util.HexFormat;

public final class Neo4jGraphLoader {
    public static final int BATCH_SIZE = 5_000;

    private final ObjectMapper mapper = new ObjectMapper();

    public GraphLoadSummary load(Path graphDirectory, String uri,
                                 String username, String password) throws Exception {
        Path nodesPath = graphDirectory.resolve("neo4j-nodes.jsonl");
        Path relationshipsPath = graphDirectory.resolve("neo4j-relationships.jsonl");
        if (!Files.isRegularFile(nodesPath) || !Files.isRegularFile(relationshipsPath)) {
            throw new IllegalArgumentException(
                    "Graph directory must contain neo4j-nodes.jsonl and neo4j-relationships.jsonl");
        }
        String generation = fingerprint(nodesPath, relationshipsPath);
        String repository = graphDirectory.getParent() == null
                ? graphDirectory.getFileName().toString()
                : graphDirectory.getParent().getFileName().toString()
                        .replaceFirst("_DISCOVER$", "");

        Map<String, String> nodeLabels = new LinkedHashMap<>();
        GraphLoadSummary actual;
        try (Driver driver = GraphDatabase.driver(uri, AuthTokens.basic(username, password));
             Session session = driver.session()) {
            applyConstraints(session);
            loadNodes(session, nodesPath, nodeLabels, generation, repository);
            loadRelationships(
                    session, relationshipsPath, nodeLabels, generation, repository);
            pruneStaleGeneration(session, generation, repository);
            actual = actualCounts(session);
        }
        return actual;
    }

    private long loadNodes(Session session, Path path, Map<String, String> nodeLabels,
                           String generation, String repository)
            throws Exception {
        Map<String, List<Map<String, Object>>> batches = new LinkedHashMap<>();
        long count = 0;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                Map<String, Object> row = readNode(line);
                String label = (String) row.get("label");
                if (!Neo4jConstraintCatalog.allowedLabel(label)) continue;
                nodeLabels.put((String) row.get("key"), label);
                List<Map<String, Object>> batch = batches.computeIfAbsent(
                        label, ignored -> new ArrayList<>(BATCH_SIZE));
                batch.add(row);
                setGeneration(row, generation, repository);
                count++;
                if (batch.size() == BATCH_SIZE) {
                    loadNodeBatch(session, label, batch);
                    batch.clear();
                }
            }
        }
        for (Map.Entry<String, List<Map<String, Object>>> entry : batches.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                loadNodeBatch(session, entry.getKey(), entry.getValue());
            }
        }
        return count;
    }

    private void loadNodeBatch(Session session, String label,
                               List<Map<String, Object>> batch) {
        session.executeWrite(tx -> {
            tx.run("UNWIND $batch AS row "
                            + "MATCH (legacy:" + label + " {key: row.key}) "
                            + "WHERE legacy.repository IS NULL "
                            + "AND NOT EXISTS { MATCH (current:" + label
                            + " {repository: row.properties.repository, key: row.key}) } "
                            + "SET legacy.repository = row.properties.repository, "
                            + "legacy.loadGeneration = row.properties.loadGeneration",
                    Map.of("batch", batch)).consume();
            tx.run("UNWIND $batch AS row "
                            + "MERGE (n:" + label
                            + " {repository: row.properties.repository, key: row.key}) "
                            + "SET n += row.properties "
                            + "RETURN count(n)",
                    Map.of("batch", batch)).consume();
            return null;
        });
    }

    private long loadRelationships(Session session, Path path,
                                   Map<String, String> nodeLabels,
                                   String generation, String repository) throws Exception {
        Map<RelationshipGroup, List<Map<String, Object>>> batches =
                new LinkedHashMap<>();
        long count = 0;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isBlank()) continue;
                Map<String, Object> row = readRelationship(line);
                String type = (String) row.get("type");
                if (!Neo4jConstraintCatalog.allowedRelationship(type)) continue;
                String start = normalizeKey((String) row.get("start"));
                String end = normalizeKey((String) row.get("end"));
                String startLabel = nodeLabels.get(start);
                String endLabel = nodeLabels.get(end);
                if (startLabel == null || endLabel == null) continue;
                row.put("start", start);
                row.put("end", end);
                RelationshipGroup group = new RelationshipGroup(type, startLabel, endLabel);
                List<Map<String, Object>> batch = batches.computeIfAbsent(
                        group, ignored -> new ArrayList<>(BATCH_SIZE));
                batch.add(row);
                setGeneration(row, generation, repository);
                count++;
                if (batch.size() == BATCH_SIZE) {
                    loadRelationshipBatch(session, group, batch);
                    batch.clear();
                }
            }
        }
        for (Map.Entry<RelationshipGroup, List<Map<String, Object>>> entry
                : batches.entrySet()) {
            if (!entry.getValue().isEmpty()) {
                loadRelationshipBatch(session, entry.getKey(), entry.getValue());
            }
        }
        return count;
    }

    private void loadRelationshipBatch(Session session, RelationshipGroup group,
                                       List<Map<String, Object>> batch) {
        session.executeWrite(tx -> tx.run(
                "UNWIND $batch AS row "
                        + "MATCH (a:" + group.startLabel()
                        + " {repository: row.properties.repository, key: row.start}) "
                        + "MATCH (b:" + group.endLabel()
                        + " {repository: row.properties.repository, key: row.end}) "
                        + "MERGE (a)-[r:" + group.type() + "]->(b) "
                        + "SET r += row.properties "
                        + "RETURN count(r)",
                Map.of("batch", batch)).consume());
    }

    @SuppressWarnings("unchecked")
    private static void setGeneration(
            Map<String, Object> row, String generation, String repository) {
        Map<String, Object> properties = (Map<String, Object>) row.get("properties");
        properties.put("loadGeneration", generation);
        properties.put("repository", repository);
    }

    private static String normalizeKey(String id) {
        int separator = id.indexOf(':');
        return separator >= 0 ? id.substring(separator + 1) : id;
    }

    private void applyConstraints(Session session) {
        session.executeWrite(tx -> {
            for (String constraint : Neo4jConstraintCatalog.legacyKeyConstraints()) {
                tx.run(constraint).consume();
            }
            for (String constraint : Neo4jConstraintCatalog.constraints()) {
                tx.run(constraint).consume();
            }
            return null;
        });
    }

    private void pruneStaleGeneration(
            Session session, String generation, String repository) {
        session.executeWrite(tx -> {
            tx.run("""
                    MATCH ()-[r]->()
                    WHERE r.repository = $repository
                      AND r.loadGeneration <> $generation
                    DELETE r
                    """, Map.of("generation", generation,
                            "repository", repository)).consume();
            tx.run("""
                    MATCH (n)
                    WHERE n.repository = $repository
                      AND n.loadGeneration <> $generation
                    DETACH DELETE n
                    """, Map.of("generation", generation,
                            "repository", repository)).consume();
            return null;
        });
    }

    private GraphLoadSummary actualCounts(Session session) {
        return session.executeRead(tx -> new GraphLoadSummary(
                tx.run("MATCH (n) RETURN count(n) AS count")
                        .single().get("count").asLong(),
                tx.run("MATCH ()-[r]->() RETURN count(r) AS count")
                        .single().get("count").asLong(),
                BATCH_SIZE));
    }

    private static String fingerprint(Path... paths) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buffer = new byte[8192];
        for (Path path : paths) {
            try (var input = Files.newInputStream(path)) {
                int count;
                while ((count = input.read(buffer)) >= 0) {
                    digest.update(buffer, 0, count);
                }
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private Map<String, Object> readNode(String line) throws Exception {
        JsonNode json = mapper.readTree(line);
        Map<String, Object> properties = new LinkedHashMap<>();
        json.path("properties").fields().forEachRemaining(entry ->
                properties.put(entry.getKey(), entry.getValue().asText()));
        String key = json.path("properties").path("key")
                .asText(json.path("id").asText());
        properties.put("key", key);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("label", json.path("label").asText());
        row.put("key", key);
        row.put("properties", properties);
        return row;
    }

    private Map<String, Object> readRelationship(String line) throws Exception {
        JsonNode json = mapper.readTree(line);
        Map<String, Object> properties = new LinkedHashMap<>();
        json.path("properties").fields().forEachRemaining(entry ->
                properties.put(entry.getKey(), entry.getValue().asText()));
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("start", json.path("start").asText());
        row.put("end", json.path("end").asText());
        row.put("type", json.path("type").asText());
        row.put("properties", properties);
        return row;
    }

    private record RelationshipGroup(String type, String startLabel, String endLabel) {
    }
}
