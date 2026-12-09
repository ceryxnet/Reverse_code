package com.enterprise.discovery.parser.java.knowledge;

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
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Neo4jBatchBuilder {
    public Neo4jBatchSummary build(Path inputDirectory, Path outputDirectory) throws IOException {
        Files.createDirectories(outputDirectory);
        Map<String, GraphNodeArtifact> nodes = new LinkedHashMap<>();
        List<GraphRelationshipArtifact> relationships = new ArrayList<>();
        long facts = 0;
        long failures = 0;
        Path normalizedOutput = outputDirectory.toAbsolutePath().normalize();

        try (var paths = Files.walk(inputDirectory)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> !file.toAbsolutePath().normalize()
                            .startsWith(normalizedOutput))
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isBlank()) continue;
                        facts++;
                        try {
                            addFact(line, nodes, relationships);
                        } catch (Exception exception) {
                            failures++;
                        }
                    }
                }
            }
        }

        writeJsonl(outputDirectory.resolve("neo4j-nodes.jsonl"),
                nodes.values().stream().map(this::nodeJson).toList());
        writeJsonl(outputDirectory.resolve("neo4j-relationships.jsonl"),
                relationships.stream().map(this::relationshipJson).toList());
        writeCypher(outputDirectory.resolve("neo4j-batch.cypher"),
                nodes.values().stream().toList(), relationships);
        return new Neo4jBatchSummary(facts, nodes.size(), relationships.size(),
                nodes.size() == 0 ? 0 : 25, 0, failures);
    }

    private void addFact(String fact, Map<String, GraphNodeArtifact> nodes,
                         List<GraphRelationshipArtifact> relationships) {
        String kind = field(fact, "kind");
        switch (kind) {
            case "JSP" -> addJsp(fact, nodes, relationships);
            case "STRUTS_ACTION" -> addStrutsAction(fact, nodes, relationships);
            case "SERVLET" -> addServlet(fact, nodes, relationships);
            case "EJB_BINDING", "EJB_BEAN" -> addEjbBean(fact, nodes, relationships);
            case "SPRING_BEAN" -> addSpringBean(fact, nodes, relationships);
            case "DB2_QUERY" -> addDb2Query(fact, nodes, relationships);
            case "E2E_FLOW" -> addE2eFlow(fact, nodes, relationships);
            case "OBJECT_FUNCTION_FLOW" -> addObjectFunctionFlow(
                    fact, nodes, relationships);
            case "CALL_EDGE" -> addCallEdge(fact, nodes, relationships);
            case "BUSINESS_CONCEPT" -> addBusinessConcept(fact, nodes, relationships);
            default -> {
                // Unknown fact kinds do not create graph entities.
            }
        }
    }

    private void addNode(String fact, Map<String, GraphNodeArtifact> nodes,
                         List<GraphRelationshipArtifact> relationships,
                         String label, String keyName, String prefix) {
        String value = field(fact, keyName);
        if (value.isBlank()) value = field(fact, "sourceFile");
        if (value.isBlank()) return;
        String id = prefix + ":" + value;
        putNode(nodes, id, label, Map.of("key", value,
                "sourceFile", field(fact, "sourceFile")));
        addSourceProvenance(nodes, relationships, id, field(fact, "sourceFile"));
    }

    private void addBusinessConcept(String fact,
                                    Map<String, GraphNodeArtifact> nodes,
                                    List<GraphRelationshipArtifact> relationships) {
        String conceptKind = field(fact, "conceptKind");
        String name = field(fact, "name");
        if (name.isBlank()) return;
        String label = "BUSINESS_RULE".equals(conceptKind)
                ? "BusinessRule"
                : "PROCESS".equals(conceptKind) ? "BusinessProcess" : "";
        if (label.isBlank()) return;
        String id = label.toLowerCase(Locale.ROOT) + ":" + name;
        putNode(nodes, id, label, Map.of(
                "key", name,
                "functionalArea", field(fact, "functionalArea"),
                "description", field(fact, "description")));
        for (String evidence : fieldArray(fact, "evidenceRefs")) {
            String sourceId = "source:" + evidence;
            putNode(nodes, sourceId, "SourceEvidence", Map.of("key", evidence));
            relationships.add(new GraphRelationshipArtifact(
                    id, sourceId, "PROVENANCE", Map.of()));
        }
    }

    private void addDb2Query(String fact, Map<String, GraphNodeArtifact> nodes,
                             List<GraphRelationshipArtifact> relationships) {
        String type = field(fact, "declaringType");
        String method = field(fact, "declaringMethod");
        if (!type.isBlank() && !method.isBlank()) {
            String methodId = "method:" + type + "." + method;
            putNode(nodes, methodId, "Method", Map.of("key", type + "." + method,
                    "sourceFile", field(fact, "sourceFile")));
            for (String table : fieldArray(fact, "tables")) {
                String tableId = "db2:" + table;
                putNode(nodes, tableId, "DB2Table", Map.of("key", table));
                String operation = field(fact, "operation");
                String relationshipType = "R".equals(operation) ? "READS_TABLE"
                        : "WRITES_TABLE";
                relationships.add(new GraphRelationshipArtifact(methodId, tableId,
                        relationshipType, Map.of(
                        "operation", operation,
                        "jdbcType", field(fact, "jdbcType"))));
            }
        }
    }

    private void addJsp(String fact, Map<String, GraphNodeArtifact> nodes,
                        List<GraphRelationshipArtifact> relationships) {
        String sourceFile = field(fact, "sourceFile");
        if (sourceFile.isBlank()) return;
        String screenId = "screen:" + sourceFile;
        putNode(nodes, screenId, "Screen",
                Map.of("key", sourceFile, "sourceFile", sourceFile));
        for (String form : fieldArray(fact, "forms")) {
            String actionId = "action:" + normalizeActionPath(form);
            putNode(nodes, actionId, "StrutsAction",
                    Map.of("key", normalizeActionPath(form)));
            relationships.add(new GraphRelationshipArtifact(
                    screenId, actionId, "ROUTES_TO", Map.of("evidence", sourceFile)));
        }
        addSourceProvenance(nodes, relationships, screenId, sourceFile);
    }

    private void addStrutsAction(String fact, Map<String, GraphNodeArtifact> nodes,
                                 List<GraphRelationshipArtifact> relationships) {
        String path = firstField(fact, "actionPath", "path");
        if (path.isBlank()) return;
        String actionId = "action:" + normalizeActionPath(path);
        putNode(nodes, actionId, "StrutsAction", Map.of(
                "key", normalizeActionPath(path),
                "actionType", firstField(fact, "actionType", "type"),
                "sourceFile", field(fact, "sourceFile")));
        String actionType = firstField(fact, "actionType", "type");
        if (!actionType.isBlank()) {
            String classId = "class:" + actionType;
            putNode(nodes, classId, "Class",
                    Map.of("key", actionType, "package", packageName(actionType)));
            relationships.add(new GraphRelationshipArtifact(
                    actionId, classId, "IMPLEMENTED_BY", Map.of()));
            addPackage(nodes, relationships, classId, actionType);
        }

        addSourceProvenance(nodes, relationships, actionId,
                field(fact, "sourceFile"));
    }

    private void addServlet(String fact, Map<String, GraphNodeArtifact> nodes,
                            List<GraphRelationshipArtifact> relationships) {
        String servletClass = field(fact, "servletClass");
        String name = field(fact, "servletName");
        if (servletClass.isBlank() && name.isBlank()) return;
        String key = name.isBlank() ? servletClass : name;
        String servletId = "servlet:" + key;
        Map<String, String> properties = new java.util.LinkedHashMap<>();
        properties.put("key", key);
        properties.put("servletClass", servletClass);
        properties.put("sourceFile", field(fact, "sourceFile"));
        properties.put("declarationType", field(fact, "declarationType"));
        properties.put("lifecycleMethods",
                String.join(",", fieldArray(fact, "lifecycleMethods")));
        List<String> patterns = fieldArray(fact, "urlPatterns");
        String pattern = patterns.isEmpty() ? "" : patterns.getFirst();
        if (!pattern.isBlank()) properties.put("urlPattern", pattern);
        putNode(nodes, servletId, "Servlet", properties);
        if (!servletClass.isBlank()) {
            String classId = "class:" + servletClass;
            putNode(nodes, classId, "Class",
                    Map.of("key", servletClass, "package", packageName(servletClass)));
            relationships.add(new GraphRelationshipArtifact(
                    servletId, classId, "IMPLEMENTED_BY", Map.of()));
            addPackage(nodes, relationships, classId, servletClass);
        }
        addSourceProvenance(nodes, relationships, servletId,
                field(fact, "sourceFile"));
    }

    private void addEjbBean(String fact, Map<String, GraphNodeArtifact> nodes,
                            List<GraphRelationshipArtifact> relationships) {
        String name = field(fact, "ejbName");
        if (name.isBlank()) return;
        String ejbId = "ejb:" + name;
        String implementation = field(fact, "implementationType");
        putNode(nodes, ejbId, "EjbBean", Map.of(
                "key", name,
                "implementationType", implementation,
                "jndiName", field(fact, "jndiName"),
                "sourceFile", field(fact, "sourceFile")));
        if (!implementation.isBlank()) {
            String classId = "class:" + implementation;
            putNode(nodes, classId, "Class", Map.of(
                    "key", implementation, "package", packageName(implementation)));
            relationships.add(new GraphRelationshipArtifact(
                    ejbId, classId, "IMPLEMENTED_BY", Map.of()));
            addPackage(nodes, relationships, classId, implementation);
        }
        addSourceProvenance(nodes, relationships, ejbId,
                field(fact, "sourceFile"));
    }

    private void addSpringBean(String fact, Map<String, GraphNodeArtifact> nodes,
                               List<GraphRelationshipArtifact> relationships) {
        String beanName = field(fact, "beanName");
        if (beanName.isBlank()) return;
        String beanId = "spring:" + beanName;
        putNode(nodes, beanId, "SpringBean", Map.of(
                "key", beanName,
                "beanClass", field(fact, "beanClass"),
                "sourceFile", field(fact, "sourceFile")));
        String beanClass = field(fact, "beanClass");
        if (!beanClass.isBlank()) {
            String classId = "class:" + beanClass;
            putNode(nodes, classId, "Class",
                    Map.of("key", beanClass, "package", packageName(beanClass)));
            relationships.add(new GraphRelationshipArtifact(
                    beanId, classId, "IMPLEMENTED_BY", Map.of()));
            addPackage(nodes, relationships, classId, beanClass);
        }
        addSourceProvenance(nodes, relationships, beanId,
                field(fact, "sourceFile"));
    }

    private void addE2eFlow(String fact, Map<String, GraphNodeArtifact> nodes,
                            List<GraphRelationshipArtifact> relationships) {
        String flowId = field(fact, "flowId");
        if (flowId.isBlank()) return;
        String physical = field(fact, "physicalObject");
        String flowNode = "flow:" + flowId;
        putNode(nodes, flowNode, "EndToEndFlow", Map.of(
                "key", flowId,
                "action", field(fact, "strutsAction"),
                "physicalObject", field(fact, "physicalObject")));
        String action = field(fact, "strutsAction");
        String entryImplementation = field(fact, "actionType");
        String entryClassId = "";
        if (!action.isBlank()) {
            String actionId = "action:" + normalizeActionPath(action);
            String presentationType = field(fact, "presentationType");
            boolean servlet = "SERVLET".equals(presentationType);
            String entryId = servlet && !field(fact, "servletName").isBlank()
                    ? "servlet:" + field(fact, "servletName") : actionId;
            putNode(nodes, entryId, servlet ? "Servlet" : "StrutsAction",
                    Map.of("key", servlet ? field(fact, "servletName")
                                    : normalizeActionPath(action),
                            "actionType", field(fact, "actionType")));
            relationships.add(new GraphRelationshipArtifact(
                    entryId, flowNode, "TRIGGERS_FLOW", Map.of()));
            if (!entryImplementation.isBlank()) {
                entryClassId = "class:" + entryImplementation;
                putNode(nodes, entryClassId, "Class", Map.of(
                        "key", entryImplementation,
                        "package", packageName(entryImplementation)));
                relationships.add(new GraphRelationshipArtifact(
                        entryId, entryClassId, "IMPLEMENTED_BY", Map.of()));
            }
        }

        String ejb = field(fact, "ejbBean");
        if (!ejb.isBlank()) {
            String ejbId = "ejb:" + ejb;
            putNode(nodes, ejbId, "EjbBean", Map.of("key", ejb));
            relationships.add(new GraphRelationshipArtifact(
                    flowNode, ejbId, "INVOKES_EJB", Map.of()));
            if (!entryClassId.isBlank()) {
                relationships.add(new GraphRelationshipArtifact(
                        entryClassId, ejbId, "INVOKES_EJB", Map.of()));
            }
        }
        String spring = field(fact, "springBean");
        if (!spring.isBlank()) {
            String springId = "spring:" + spring;
            putNode(nodes, springId, "SpringBean", Map.of("key", spring));
            relationships.add(new GraphRelationshipArtifact(
                    flowNode, springId, "INVOKES_SPRING", Map.of()));
            if (!entryClassId.isBlank()) {
                relationships.add(new GraphRelationshipArtifact(
                        entryClassId, springId, "INVOKES_SPRING", Map.of()));
            }
        }
        String daoMethod = field(fact, "daoMethod");
        if (!daoMethod.isBlank()) {
            String type = field(fact, "actionType");
            String methodKey = (type.isBlank() ? "unknown" : type) + "." + daoMethod;
            String methodId = "method:" + methodKey;
            putNode(nodes, methodId, "Method", Map.of("key", methodKey));
            relationships.add(new GraphRelationshipArtifact(
                    flowNode, methodId, "EXECUTES_METHOD", Map.of()));
            String previousServiceId = !ejb.isBlank() ? "ejb:" + ejb
                    : !spring.isBlank() ? "spring:" + spring : entryClassId;
            if (!previousServiceId.isBlank()) {
                relationships.add(new GraphRelationshipArtifact(
                        previousServiceId, methodId, "EXECUTES_METHOD",
                        Map.of("flowId", flowId)));
            }
            if (!physical.isBlank()) {
                relationships.add(new GraphRelationshipArtifact(
                        methodId, "db2:" + physical, "ACCESSES_DB2",
                        Map.of("operation", field(fact, "operation"))));
            }
        }
        if (!physical.isBlank()) {
            String db = "db2:" + physical;
            putNode(nodes, db, "DB2Table", Map.of("key", physical));
            relationships.add(new GraphRelationshipArtifact(flowNode, db,
                    "PART_OF_FLOW", Map.of("operation", field(fact, "operation"))));
        }
    }

    private void addObjectFunctionFlow(
            String fact, Map<String, GraphNodeArtifact> nodes,
            List<GraphRelationshipArtifact> relationships) {
        String entryType = field(fact, "entryType");
        String entryName = field(fact, "entryName");
        String entryClass = field(fact, "entryClass");
        String declaringType = field(fact, "declaringType");
        String declaringMethod = field(fact, "declaringMethod");
        String objectFunction = field(fact, "objectFunction");
        if (entryName.isBlank() || objectFunction.isBlank()) return;

        boolean servlet = "SERVLET".equalsIgnoreCase(entryType);
        String entryId = (servlet ? "servlet:" : "action:")
                + (servlet ? entryName : normalizeActionPath(entryName));
        putNode(nodes, entryId, servlet ? "Servlet" : "StrutsAction",
                Map.of("key", servlet ? entryName : normalizeActionPath(entryName)));

        String implementation = entryClass.isBlank() ? declaringType : entryClass;
        String previousId = entryId;
        if (!implementation.isBlank()) {
            String classId = "class:" + implementation;
            putNode(nodes, classId, "Class", Map.of(
                    "key", implementation, "package", packageName(implementation)));
            relationships.add(new GraphRelationshipArtifact(
                    entryId, classId, "IMPLEMENTED_BY", Map.of()));
            previousId = classId;
        }
        if (!declaringType.isBlank() && !declaringMethod.isBlank()) {
            String methodId = "method:" + declaringType + "." + declaringMethod;
            putNode(nodes, methodId, "Method", Map.of(
                    "key", declaringType + "." + declaringMethod,
                    "sourceFile", field(fact, "sourceFile")));
            relationships.add(new GraphRelationshipArtifact(
                    previousId, methodId, "EXECUTES_METHOD", Map.of()));
            previousId = methodId;
        }
        String functionId = "object-function:" + objectFunction;
        putNode(nodes, functionId, "ObjectFunction", Map.of(
                "key", objectFunction,
                "objectName", field(fact, "objectName"),
                "functionCode", field(fact, "functionCode"),
                "resolutionKind", field(fact, "resolutionKind")));
        relationships.add(new GraphRelationshipArtifact(
                previousId, functionId, "RESOLVES_FUNCTION", Map.of(
                        "resolutionKey", field(fact, "resolutionKey"))));
    }

    private void addCallEdge(String fact, Map<String, GraphNodeArtifact> nodes,
                             List<GraphRelationshipArtifact> relationships) {
        String caller = field(fact, "callerType");
        String callerMethod = field(fact, "callerMethod");
        String callee = field(fact, "calleeType");
        String calleeMethod = field(fact, "calleeMethod");
        if (caller.isBlank() || callee.isBlank()) return;
        String callerId = "method:" + caller + "." + callerMethod;
        String calleeId = "method:" + callee + "." + calleeMethod;
        String callerClassId = "class:" + caller;
        String calleeClassId = "class:" + callee;
        putNode(nodes, callerClassId, "Class",
                Map.of("key", caller, "package", packageName(caller)));
        putNode(nodes, calleeClassId, "Class",
                Map.of("key", callee, "package", packageName(callee)));
        putNode(nodes, callerId, "Method", Map.of("key", caller + "." + callerMethod));
        putNode(nodes, calleeId, "Method", Map.of("key", callee + "." + calleeMethod));
        addPackage(nodes, relationships, callerClassId, caller);
        addPackage(nodes, relationships, calleeClassId, callee);
        relationships.add(new GraphRelationshipArtifact(
                callerClassId, callerId, "CONTAINS", Map.of()));
        relationships.add(new GraphRelationshipArtifact(
                calleeClassId, calleeId, "CONTAINS", Map.of()));
        relationships.add(new GraphRelationshipArtifact(callerId, calleeId,
                "CALLS", Map.of("resolution", field(fact, "resolution"))));
    }

    private void addPackage(Map<String, GraphNodeArtifact> nodes,
                            List<GraphRelationshipArtifact> relationships,
                            String classId, String typeName) {
        String packageName = packageName(typeName);
        if (packageName.isBlank()) return;
        String packageId = "package:" + packageName;
        putNode(nodes, packageId, "Package", Map.of("key", packageName));
        relationships.add(new GraphRelationshipArtifact(
                packageId, classId, "CONTAINS", Map.of()));
    }

    private static String packageName(String typeName) {
        int separator = typeName.lastIndexOf('.');
        return separator < 0 ? "" : typeName.substring(0, separator);
    }

    private static String normalizeActionPath(String path) {
        String normalized = path.trim();
        int query = normalized.indexOf('?');
        if (query >= 0) normalized = normalized.substring(0, query);
        if (!normalized.startsWith("/")) normalized = "/" + normalized;
        if (normalized.endsWith(".do")) normalized = normalized.substring(
                0, normalized.length() - 3);
        return normalized;
    }

    private static String firstField(String line, String... names) {
        for (String name : names) {
            String value = field(line, name);
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private void addSourceProvenance(Map<String, GraphNodeArtifact> nodes,
                                     List<GraphRelationshipArtifact> relationships,
                                     String nodeId, String sourceFile) {
        if (sourceFile.isBlank()) return;
        String sourceId = "source:" + sourceFile;
        putNode(nodes, sourceId, "SourceEvidence", Map.of("key", sourceFile));
        relationships.add(new GraphRelationshipArtifact(
                nodeId, sourceId, "PROVENANCE", Map.of()));
    }

    private static void putNode(Map<String, GraphNodeArtifact> nodes,
                                String id, String label,
                                Map<String, String> properties) {
        nodes.putIfAbsent(id, new GraphNodeArtifact(id, label, properties));
    }

    private String nodeJson(GraphNodeArtifact node) {
        return "{\"id\":\"" + escape(node.id())
                + "\",\"label\":\"" + escape(node.label())
                + "\",\"properties\":" + propertiesJson(node.properties()) + "}";
    }

    private String relationshipJson(GraphRelationshipArtifact relationship) {
        return "{\"start\":\"" + escape(relationship.startId())
                + "\",\"end\":\"" + escape(relationship.endId())
                + "\",\"type\":\"" + escape(relationship.type())
                + "\",\"properties\":" + propertiesJson(relationship.properties()) + "}";
    }

    private void writeCypher(Path path, List<GraphNodeArtifact> nodes,
                             List<GraphRelationshipArtifact> relationships)
            throws IOException {
        List<String> lines = new ArrayList<>();
        lines.add("CREATE CONSTRAINT source_evidence_key IF NOT EXISTS FOR (n:SourceEvidence) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT method_key IF NOT EXISTS FOR (n:Method) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT db2_table_key IF NOT EXISTS FOR (n:DB2Table) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT screen_key IF NOT EXISTS FOR (n:JSP) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT action_key IF NOT EXISTS FOR (n:StrutsAction) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT servlet_key IF NOT EXISTS FOR (n:Servlet) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT flow_key IF NOT EXISTS FOR (n:E2EFlow) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT business_rule_key IF NOT EXISTS FOR (n:BusinessRule) REQUIRE n.key IS UNIQUE;");
        lines.add("CREATE CONSTRAINT business_process_key IF NOT EXISTS FOR (n:BusinessProcess) REQUIRE n.key IS UNIQUE;");
        lines.add("");
        Map<String, List<GraphNodeArtifact>> groupedNodes = new LinkedHashMap<>();
        nodes.forEach(node -> groupedNodes.computeIfAbsent(node.label(),
                key -> new ArrayList<>()).add(node));
        for (Map.Entry<String, List<GraphNodeArtifact>> entry : groupedNodes.entrySet()) {
            lines.add("UNWIND $nodes AS row");
            lines.add("MERGE (n:" + entry.getKey() + " {key: row.key})");
            lines.add("SET n += row.properties;");
            lines.add("");
        }
        Map<String, List<GraphRelationshipArtifact>> groupedRelationships =
                new LinkedHashMap<>();
        relationships.forEach(relationship ->
                groupedRelationships.computeIfAbsent(relationship.type(),
                        key -> new ArrayList<>()).add(relationship));
        for (Map.Entry<String, List<GraphRelationshipArtifact>> entry
                : groupedRelationships.entrySet()) {
            lines.add("UNWIND $relationships AS row");
            lines.add("MATCH (a {key: row.start})");
            lines.add("MATCH (b {key: row.end})");
            lines.add("MERGE (a)-[r:" + entry.getKey() + "]->(b)");
            lines.add("SET r += row.properties;");
            lines.add("");
        }
        writeJsonl(path, lines);
    }

    private static GraphNodeArtifact findNode(List<GraphNodeArtifact> nodes, String id) {
        return nodes.stream().filter(node -> node.id().equals(id)).findFirst().orElseThrow();
    }

    private void writeJsonl(Path path, List<String> lines) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(path, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : lines) {
                writer.write(line);
                writer.newLine();
            }
        }
    }

    private static String propertiesJson(Map<String, String> properties) {
        List<String> entries = new ArrayList<>();
        properties.forEach((key, value) ->
                entries.add("\"" + escape(key) + "\":\"" + escape(value) + "\""));
        return "{" + String.join(",", entries) + "}";
    }

    private static String cypherString(String value) {
        return "'" + escape(value).replace("'", "\\'") + "'";
    }

    private static String field(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"([^\"]*)\"")
                .matcher(line);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static List<String> fieldArray(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\\[(.*?)\\]")
                .matcher(line);
        if (!matcher.find()) return List.of();
        Matcher values = Pattern.compile("\"([^\"]+)\"").matcher(matcher.group(1));
        List<String> result = new ArrayList<>();
        while (values.find()) result.add(values.group(1));
        return result;
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
