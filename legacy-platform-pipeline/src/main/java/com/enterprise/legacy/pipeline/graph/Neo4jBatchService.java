package com.enterprise.legacy.pipeline.graph;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Neo4jBatchService {
    private static final String CHECKPOINT_SUFFIX = ".neo4j-checkpoint.tsv";
    private static final String NODES_SUFFIX = ".neo4j-nodes.jsonl";
    private static final String REL_SUFFIX = ".neo4j-relationships.jsonl";
    private static final String CYPHER_SUFFIX = ".neo4j-batch.cypher";

    public KnowledgeGraphSummary build(Path inputDirectory, Path outputDirectory) throws IOException {
        Path input = inputDirectory.toAbsolutePath().normalize();
        if (!Files.isDirectory(input)) {
            throw new IllegalArgumentException("Input directory is not a directory: " + input);
        }
        Files.createDirectories(outputDirectory);

        String inputKey = hashInput(input);
        Path checkpoint = outputDirectory.resolve(input.getFileName() + CHECKPOINT_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        if (inputKey.equals(prior.get("input"))) {
            long nodes = countLines(outputDirectory.resolve(input.getFileName() + NODES_SUFFIX));
            long relationships = countLines(outputDirectory.resolve(input.getFileName() + REL_SUFFIX));
            writeCheckpoint(checkpoint, Map.of("input", inputKey));
            return new KnowledgeGraphSummary(countInputFacts(input), nodes,
                    relationships, 6, 5, 1, 0);
        }

        Map<String, GraphNodeFact> nodes = new LinkedHashMap<>();
        List<GraphRelationshipFact> relationships = new ArrayList<>();
        List<String> facts = readAllJsonl(input);
        for (String fact : facts) addFact(fact, nodes, relationships);

        writeLines(outputDirectory.resolve(input.getFileName() + NODES_SUFFIX),
                nodes.values().stream().map(this::nodeJson).toList());
        writeLines(outputDirectory.resolve(input.getFileName() + REL_SUFFIX),
                relationships.stream().map(this::relationshipJson).toList());
        writeCypher(outputDirectory.resolve(input.getFileName() + CYPHER_SUFFIX),
                nodes.values().stream().toList(), relationships);
        writeCheckpoint(checkpoint, Map.of("input", inputKey));

        return new KnowledgeGraphSummary(facts.size(), nodes.size(),
                relationships.size(), 6, 5, 0, 0);
    }

    private void addFact(String fact, Map<String, GraphNodeFact> nodes,
                         List<GraphRelationshipFact> relationships) {
        String kind = field(fact, "kind");
        switch (kind) {
            case "JSP" -> addNode(fact, nodes, relationships,
                    "Screen", "sourceFile", "screen");
            case "STRUTS_ACTION" -> addNode(fact, nodes, relationships,
                    "StrutsAction", "path", "action");
            case "FORM_BEAN" -> addNode(fact, nodes, relationships,
                    "FormBean", "name", "form");
            case "EJB_BEAN" -> addNode(fact, nodes, relationships,
                    "EjbBean", "ejbName", "ejb");
            case "JNDI_LOOKUP" -> addNode(fact, nodes, relationships,
                    "JndiLookup", "jndiName", "jndi");
            case "SPRING_BEAN" -> addNode(fact, nodes, relationships,
                    "SpringBean", "id", "spring");
            case "SPRING_TRANSACTION" -> addNode(fact, nodes, relationships,
                    "TransactionBoundary", "target", "transaction");
            case "TABLE" -> addDbNode(fact, nodes, relationships, "Db2Table", "objectName");
            case "VIEW" -> addDbNode(fact, nodes, relationships, "Db2View", "objectName");
            case "PROCEDURE" -> addDbNode(fact, nodes, relationships, "Db2Procedure", "objectName");
            case "FUNCTION" -> addDbNode(fact, nodes, relationships, "Db2Function", "objectName");
            case "TRIGGER" -> addDbNode(fact, nodes, relationships, "Db2Trigger", "objectName");
            case "CALL_EDGE" -> addCallEdge(fact, nodes, relationships);
            case "DB2_QUERY" -> addQuery(fact, nodes, relationships);
            case "E2E_FLOW" -> addFlow(fact, nodes, relationships);
            default -> {
                // Unknown facts add no graph entity.
            }
        }
    }

    private void addNode(String fact, Map<String, GraphNodeFact> nodes,
                         List<GraphRelationshipFact> relationships,
                         String label, String keyName, String prefix) {
        String value = field(fact, keyName);
        if (value.isBlank()) value = field(fact, "sourceFile");
        if (value.isBlank()) return;
        String id = prefix + ":" + value;
        putNode(nodes, id, label, Map.of(
                "key", value,
                "sourceFile", field(fact, "sourceFile")));
        addProvenance(nodes, relationships, id, field(fact, "sourceFile"));
    }

    private void addDbNode(String fact, Map<String, GraphNodeFact> nodes,
                           List<GraphRelationshipFact> relationships,
                           String label, String keyName) {
        String name = field(fact, keyName);
        if (name.isBlank()) return;
        String schema = field(fact, "schemaName");
        String qualified = schema.isBlank() ? name : schema + "." + name;
        String id = "db2:" + qualified;
        putNode(nodes, id, label, Map.of(
                "key", qualified,
                "name", name,
                "schema", schema,
                "sourceFile", field(fact, "sourceFile")));
        addProvenance(nodes, relationships, id, field(fact, "sourceFile"));
    }

    private void addCallEdge(String fact, Map<String, GraphNodeFact> nodes,
                             List<GraphRelationshipFact> relationships) {
        String caller = field(fact, "caller");
        String callee = field(fact, "callee");
        if (caller.isBlank() || callee.isBlank()) return;
        String callerId = "method:" + caller;
        String calleeId = "method:" + callee;
        putNode(nodes, callerId, "Method", Map.of(
                "key", caller, "sourceFile", field(fact, "sourceFile")));
        putNode(nodes, calleeId, "Method", Map.of(
                "key", callee, "sourceFile", field(fact, "sourceFile")));
        relationships.add(new GraphRelationshipFact(callerId, calleeId,
                "CALLS", Map.of("resolution", field(fact, "resolution"))));
    }

    private void addQuery(String fact, Map<String, GraphNodeFact> nodes,
                          List<GraphRelationshipFact> relationships) {
        String type = field(fact, "declaringType");
        String method = field(fact, "declaringMethod");
        if (type.isBlank() || method.isBlank()) return;
        String methodId = "method:" + type + "." + method;
        putNode(nodes, methodId, "Method", Map.of(
                "key", type + "." + method,
                "sourceFile", field(fact, "sourceFile")));
        for (String table : fieldArray(fact, "tables")) {
            String tableId = "db2:" + table;
            putNode(nodes, tableId, "Db2Object",
                    Map.of("key", table, "sourceFile", field(fact, "sourceFile")));
            relationships.add(new GraphRelationshipFact(methodId, tableId,
                    "READS_OR_WRITES", Map.of(
                    "operation", field(fact, "operation"),
                    "jdbcType", field(fact, "jdbcType"))));
        }
        for (String procedure : fieldArray(fact, "storedProcedures")) {
            String procedureId = "db2:" + procedure;
            putNode(nodes, procedureId, "Db2Procedure",
                    Map.of("key", procedure, "sourceFile", field(fact, "sourceFile")));
            relationships.add(new GraphRelationshipFact(methodId, procedureId,
                    "CALLS_DB2", Map.of("jdbcType", field(fact, "jdbcType"))));
        }
    }

    private void addFlow(String fact, Map<String, GraphNodeFact> nodes,
                         List<GraphRelationshipFact> relationships) {
        String flowId = field(fact, "flowId");
        if (flowId.isBlank()) return;
        String flowNodeId = "flow:" + flowId;
        putNode(nodes, flowNodeId, "EndToEndFlow", Map.of(
                "key", flowId,
                "action", field(fact, "strutsAction"),
                "physicalObject", field(fact, "physicalObject"),
                "transaction", field(fact, "transaction")));

        String screen = field(fact, "screen");
        if (!screen.isBlank()) {
            String screenId = "screen:" + screen;
            putNode(nodes, screenId, "Screen", Map.of("key", screen));
            relationships.add(new GraphRelationshipFact(screenId, flowNodeId, "STARTS", Map.of()));
        }
        String action = field(fact, "strutsAction");
        if (!action.isBlank()) {
            String actionId = "action:" + action;
            putNode(nodes, actionId, "StrutsAction", Map.of("key", action));
            relationships.add(new GraphRelationshipFact(actionId, flowNodeId, "EXECUTES", Map.of()));
        }
        String physical = field(fact, "physicalObject");
        if (!physical.isBlank()) {
            String dbId = "db2:" + physical;
            putNode(nodes, dbId, "Db2Object", Map.of("key", physical));
            relationships.add(new GraphRelationshipFact(flowNodeId, dbId,
                    "ACCESSES", Map.of(
                    "operation", field(fact, "operation"),
                    "jdbcType", field(fact, "jdbcType"))));
        }
    }

    private void addProvenance(Map<String, GraphNodeFact> nodes,
                               List<GraphRelationshipFact> relationships,
                               String nodeId, String sourceFile) {
        if (sourceFile.isBlank()) return;
        String sourceId = "source:" + sourceFile;
        putNode(nodes, sourceId, "SourceEvidence", Map.of("key", sourceFile));
        relationships.add(new GraphRelationshipFact(
                nodeId, sourceId, "PROVENANCE", Map.of()));
    }

    private static void putNode(Map<String, GraphNodeFact> nodes, String id,
                                String label, Map<String, String> properties) {
        nodes.putIfAbsent(id, new GraphNodeFact(id, label, properties));
    }

    private String nodeJson(GraphNodeFact node) {
        return "{\"id\":\"" + escape(node.id())
                + "\",\"label\":\"" + escape(node.label())
                + "\",\"properties\":" + propertiesJson(node.properties()) + "}";
    }

    private String relationshipJson(GraphRelationshipFact relationship) {
        return "{\"start\":\"" + escape(relationship.startNodeId())
                + "\",\"end\":\"" + escape(relationship.endNodeId())
                + "\",\"type\":\"" + escape(relationship.type())
                + "\",\"properties\":" + propertiesJson(relationship.properties()) + "}";
    }

    private void writeCypher(Path path, List<GraphNodeFact> nodes,
                             List<GraphRelationshipFact> relationships) throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("CREATE CONSTRAINT source_evidence_key IF NOT EXISTS FOR (n:SourceEvidence) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT method_key IF NOT EXISTS FOR (n:Method) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT db2_object_key IF NOT EXISTS FOR (n:Db2Object) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT screen_key IF NOT EXISTS FOR (n:Screen) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT action_key IF NOT EXISTS FOR (n:StrutsAction) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT flow_key IF NOT EXISTS FOR (n:EndToEndFlow) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE INDEX ejb_key IF NOT EXISTS FOR (n:EjbBean) ON (n.key);");
        lines.add("CREATE INDEX spring_key IF NOT EXISTS FOR (n:SpringBean) ON (n.key);");
        lines.add("CREATE INDEX transaction_key IF NOT EXISTS FOR (n:TransactionBoundary) ON (n.key);");
        lines.add("CREATE INDEX db2_table_key IF NOT EXISTS FOR (n:Db2Table) ON (n.key);");
        lines.add("CREATE INDEX db2_procedure_key IF NOT EXISTS FOR (n:Db2Procedure) ON (n.key);");
        lines.add("");
        for (GraphNodeFact node : nodes) {
            lines.add("MERGE (n:" + node.label() + " {key:"
                    + cypherString(node.properties().getOrDefault("key", node.id())) + "});");
        }
        for (GraphRelationshipFact relationship : relationships) {
            GraphNodeFact start = findNode(nodes, relationship.startNodeId());
            GraphNodeFact end = findNode(nodes, relationship.endNodeId());
            String startKey = start.properties().getOrDefault("key", start.id());
            String endKey = end.properties().getOrDefault("key", end.id());
            lines.add("MATCH (a:" + start.label() + " {key:" + cypherString(startKey) + "}) "
                    + "MATCH (b:" + end.label() + " {key:" + cypherString(endKey) + "}) "
                    + "MERGE (a)-[:" + relationship.type() + "]->(b);");
        }
        writeLines(path, lines);
    }

    private static GraphNodeFact findNode(List<GraphNodeFact> nodes, String id) {
        return nodes.stream().filter(node -> node.id().equals(id)).findFirst().orElseThrow();
    }

    private static String cypherString(String value) {
        return "'" + escape(value).replace("'", "\\'") + "'";
    }

    private static String propertiesJson(Map<String, String> properties) {
        List<String> entries = new ArrayList<>();
        properties.forEach((key, value) -> entries.add("\"" + escape(key)
                + "\":\"" + escape(value) + "\""));
        return "{" + String.join(",", entries) + "}";
    }

    private long countLines(Path path) throws IOException {
        if (!Files.exists(path)) return 0;
        try (var lines = Files.lines(path, StandardCharsets.UTF_8)) {
            return lines.count();
        }
    }

    private long countInputFacts(Path input) throws IOException {
        long count = 0;
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                try (var lines = Files.lines(path, StandardCharsets.UTF_8)) {
                    count += lines.count();
                }
            }
        }
        return count;
    }

    private List<String> readAllJsonl(Path input) throws IOException {
        List<String> result = new ArrayList<>();
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.isBlank()) result.add(line);
                    }
                }
            }
        }
        return result;
    }

    private String hashInput(Path input) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String line : readAllJsonl(input)) {
                digest.update(line.getBytes(StandardCharsets.UTF_8));
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private Map<String, String> readCheckpoint(Path checkpoint) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(checkpoint)) return values;
        try (BufferedReader reader = Files.newBufferedReader(checkpoint, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int separator = line.indexOf('\t');
                if (separator > 0) values.put(line.substring(0, separator),
                        line.substring(separator + 1));
            }
        }
        return values;
    }

    private void writeCheckpoint(Path checkpoint, Map<String, String> current) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(checkpoint, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (var entry : current.entrySet()) {
                writer.write(entry.getKey());
                writer.write('\t');
                writer.write(entry.getValue());
                writer.newLine();
            }
        }
    }

    private void writeLines(Path path, List<String> lines) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : lines) {
                writer.write(line);
                writer.newLine();
            }
        }
    }

    private static String field(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"(.*?)\"")
                .matcher(line);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static List<String> fieldArray(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\\[(.*?)\\]")
                .matcher(line);
        if (!matcher.find()) return List.of();
        Matcher values = Pattern.compile("\"(.*?)\"").matcher(matcher.group(1));
        List<String> result = new ArrayList<>();
        while (values.find()) result.add(values.group(1));
        return result;
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(Character.forDigit((value >>> 4) & 0xf, 16))
                .append(Character.forDigit(value & 0xf, 16));
        return result.toString();
    }

    private static String escape(String value) {
        if (value == null) return "";
        StringBuilder escaped = new StringBuilder();
        for (char character : value.toCharArray()) {
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> escaped.append(character);
            }
        }
        return escaped.toString();
    }
}
