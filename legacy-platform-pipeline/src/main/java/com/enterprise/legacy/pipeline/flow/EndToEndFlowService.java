package com.enterprise.legacy.pipeline.flow;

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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EndToEndFlowService {
    private static final String CHECKPOINT_SUFFIX = ".e2e-flow-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".e2e-flows.jsonl";

    public EndToEndFlowSummary correlate(Path inputDirectory, Path outputDirectory) throws IOException {
        Path input = inputDirectory.toAbsolutePath().normalize();
        if (!Files.isDirectory(input)) {
            throw new IllegalArgumentException("Input directory is not a directory: " + input);
        }
        Files.createDirectories(outputDirectory);
        Path checkpoint = outputDirectory.resolve(input.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(input.getFileName() + JSONL_SUFFIX);

        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();
        List<String> web = readJsonlLines(input, List.of(".web-facts.jsonl"));
        List<String> ejb = readJsonlLines(input, List.of(".ejb-jndi.jsonl"));
        List<String> spring = readJsonlLines(input, List.of(".spring-facts.jsonl"));
        List<String> lineage = readJsonlLines(input, List.of(".db2-lineage.jsonl"));
        String inputKey = sha256Lines(web, ejb, spring, lineage);
        String priorKey = prior.get("input");
        if (inputKey.equals(priorKey) && Files.exists(jsonl)) {
            writeCheckpoint(checkpoint, Map.of("input", inputKey));
            long flows = countKind(jsonl, "E2E_FLOW");
            long unresolved = countLines(jsonl, "\"unresolvedSteps\":[^]]*[^\\[]");
            return new EndToEndFlowSummary(web.size(), ejb.size(), spring.size(),
                    lineage.size(), flows, flows, unresolved, 1, 0);
        }

        List<JspNode> screens = extractScreens(web);
        List<ActionNode> actions = extractActions(web);
        List<EjbNode> beans = extractEjbs(ejb);
        List<SpringNode> springBeans = extractSpring(spring);
        List<TransactionNode> transactions = extractTransactions(spring);
        List<LineageNode> db2 = extractLineage(lineage);

        List<EndToEndFlowFact> flows = new ArrayList<>();
        Totals totals = new Totals();
        for (ActionNode action : actions) {
            JspNode screen = matchingScreen(screens, action.path());
            EjbNode ejbMatch = matchingEjb(beans, action.type(), action.name());
            SpringNode springMatch = matchingSpring(springBeans, action.type());
            List<LineageNode> dbMatches = matchingLineage(db2,
                    action.type(), springMatch, ejbMatch);

            if (dbMatches.isEmpty()) {
                LineageNode missing = new LineageNode("", "", "", "", "", List.of(""));
                dbMatches = List.of(missing);
            }
            for (LineageNode query : dbMatches) {
                List<String> sourceRefs = new ArrayList<>();
                List<String> unresolved = new ArrayList<>();
                if (screen != null) sourceRefs.add(screen.source());
                else unresolved.add("JSP");
                if (!action.type().isBlank()) sourceRefs.add(action.source());
                else unresolved.add("STRUTS_ACTION");
                if (ejbMatch != null) sourceRefs.add(ejbMatch.source());
                else unresolved.add("EJB");
                if (springMatch != null) sourceRefs.add(springMatch.source());
                else unresolved.add("SPRING");
                if (query.source().isBlank()) unresolved.add("DAO/DB2");
                else {
                    sourceRefs.add(query.source());
                    sourceRefs.addAll(query.tables());
                }

                String transaction = matchingTransaction(transitionsText(transactions),
                        action.type(), springMatch, query);
                String physical = query.tables().isEmpty() ? "" : query.tables().getFirst();
                String flowId = sha256Simple(
                        action.path() + "|" + action.type() + "|" + physical + "|" + query.method());
                flows.add(new EndToEndFlowFact(
                        flowId,
                        screen == null ? "" : screen.source(),
                        action.path(),
                        action.type(),
                        ejbMatch == null ? "" : ejbMatch.name(),
                        springMatch == null ? "" : springMatch.name(),
                        query.method(),
                        query.jdbcType(),
                        query.operation(),
                        physical,
                        transaction,
                        distinct(sourceRefs),
                        distinct(unresolved)));
                totals.flows++;
                if (unresolved.isEmpty()) totals.resolvedVerticalFlows++;
                totals.unresolvedSteps += unresolved.size();
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (EndToEndFlowFact flow : flows) {
                writer.write("{\"kind\":\"E2E_FLOW\"," + toJson(flow) + "}");
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, Map.of("input", inputKey));
        return new EndToEndFlowSummary(web.size(), ejb.size(), spring.size(),
                lineage.size(), totals.flows, totals.resolvedVerticalFlows,
                totals.unresolvedSteps, 0, 0);
    }

    private static List<String> readJsonlLines(Path input, List<String> suffixes) throws IOException {
        List<String> lines = new ArrayList<>();
        if (!Files.isDirectory(input)) return lines;
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)::iterator) {
                String name = path.getFileName().toString();
                if (suffixes.stream().noneMatch(name::endsWith)) continue;
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.isBlank()) lines.add(line);
                    }
                }
            }
        }
        return lines;
    }

    private List<JspNode> extractScreens(List<String> web) {
        List<JspNode> result = new ArrayList<>();
        for (String line : web) {
            if (!line.contains("\"kind\":\"JSP\"")) continue;
            result.add(new JspNode(field(line, "sourceFile"),
                    fieldArray(line, "actions")));
        }
        return result;
    }

    private List<ActionNode> extractActions(List<String> web) {
        List<ActionNode> result = new ArrayList<>();
        for (String line : web) {
            if (!line.contains("\"kind\":\"STRUTS_ACTION\"")) continue;
            result.add(new ActionNode(field(line, "path"), field(line, "name"),
                    field(line, "type"), field(line, "sourceFile")));
        }
        return result;
    }

    private List<EjbNode> extractEjbs(List<String> ejb) {
        List<EjbNode> result = new ArrayList<>();
        for (String line : ejb) {
            if (!line.contains("\"kind\":\"EJB_BEAN\"")) continue;
            result.add(new EjbNode(field(line, "ejbName"),
                    field(line, "implementation"), field(line, "sourceFile")));
        }
        return result;
    }

    private List<SpringNode> extractSpring(List<String> spring) {
        List<SpringNode> result = new ArrayList<>();
        for (String line : spring) {
            if (!line.contains("\"kind\":\"SPRING_BEAN\"")) continue;
            result.add(new SpringNode(field(line, "id"), field(line, "className"),
                    field(line, "sourceFile")));
        }
        return result;
    }

    private List<TransactionNode> extractTransactions(List<String> spring) {
        List<TransactionNode> result = new ArrayList<>();
        for (String line : spring) {
            if (!line.contains("\"kind\":\"SPRING_TRANSACTION\"")) continue;
            result.add(new TransactionNode(field(line, "target"),
                    fieldArray(line, "methods"), field(line, "sourceFile")));
        }
        return result;
    }

    private List<LineageNode> extractLineage(List<String> lineage) {
        List<LineageNode> result = new ArrayList<>();
        for (String line : lineage) {
            if (!line.contains("\"kind\":\"DB2_QUERY\"")) continue;
            result.add(new LineageNode(field(line, "sourceFile"),
                    field(line, "declaringType"),
                    field(line, "declaringMethod"),
                    field(line, "jdbcType"),
                    field(line, "operation"),
                    fieldArray(line, "tables")));
        }
        return result;
    }

    private JspNode matchingScreen(List<JspNode> screens, String actionPath) {
        for (JspNode screen : screens) {
            for (String action : screen.actions()) {
                if (action.contains(actionPath) || actionPath.contains(action)) {
                    return screen;
                }
            }
        }
        return screens.isEmpty() ? null : screens.getFirst();
    }

    private EjbNode matchingEjb(List<EjbNode> beans, String actionType, String actionName) {
        for (EjbNode bean : beans) {
            if (actionType.contains(simpleName(bean.implementation()))
                    || actionName.equals(bean.name())
                    || actionType.contains(bean.name())) {
                return bean;
            }
        }
        return beans.isEmpty() ? null : beans.getFirst();
    }

    private SpringNode matchingSpring(List<SpringNode> beans, String actionType) {
        for (SpringNode bean : beans) {
            if (actionType.contains(simpleName(bean.className()))
                    || actionType.contains(bean.name())) {
                return bean;
            }
        }
        return beans.isEmpty() ? null : beans.getFirst();
    }

    private List<LineageNode> matchingLineage(List<LineageNode> lineage,
                                               String actionType,
                                               SpringNode spring,
                                               EjbNode ejb) {
        List<LineageNode> matches = new ArrayList<>();
        String[] candidates = {
                actionType, spring == null ? "" : spring.className(),
                ejb == null ? "" : ejb.implementation()
        };
        for (LineageNode query : lineage) {
            for (String candidate : candidates) {
                if (!candidate.isBlank()
                        && (query.declaringType().contains(simpleName(candidate))
                        || simpleName(candidate).contains(simpleName(query.declaringType())))) {
                    matches.add(query);
                    break;
                }
            }
        }
        return matches.isEmpty() ? lineage : matches;
    }

    private String matchingTransaction(List<TransactionNode> transactions,
                                       String actionType,
                                       SpringNode spring,
                                       LineageNode query) {
        for (TransactionNode transaction : transactions) {
            if ((!actionType.isBlank() && transaction.source().contains(actionType))
                    || (spring != null && transaction.source().contains(spring.source()))
                    || transaction.methods().contains(query.method())) {
                return "PROPAGATING:" + transaction.target();
            }
        }
        return "UNKNOWN";
    }

    private static List<TransactionNode> transitionsText(List<TransactionNode> transactions) {
        return transactions;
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

    private static String simpleName(String value) {
        int separator = value.lastIndexOf('.');
        return separator >= 0 ? value.substring(separator + 1) : value;
    }

    private static List<String> distinct(List<String> values) {
        Set<String> distinct = new LinkedHashSet<>();
        for (String value : values) if (!value.isBlank()) distinct.add(value);
        return List.copyOf(distinct);
    }

    private static String sha256Lines(List<String>... groups) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (List<String> group : groups) {
                for (String line : group) digest.update(line.getBytes(StandardCharsets.UTF_8));
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String sha256Simple(String value) {
        try {
            return hex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) result.append(Character.forDigit((value >>> 4) & 0xf, 16))
                .append(Character.forDigit(value & 0xf, 16));
        return result.toString();
    }

    private static long countKind(Path jsonl, String kind) throws IOException {
        long count = 0;
        try (BufferedReader reader = Files.newBufferedReader(jsonl, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.contains("\"kind\":\"" + kind + "\"")) count++;
            }
        }
        return count;
    }

    private static long countLines(Path jsonl, String notUsed) throws IOException {
        long count = 0;
        try (BufferedReader reader = Files.newBufferedReader(jsonl, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = Pattern.compile("\"unresolvedSteps\":\\[(.*?)\\]").matcher(line);
                if (matcher.find() && !matcher.group(1).isBlank()) count++;
            }
        }
        return count;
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

    private static String toJson(EndToEndFlowFact flow) {
        return "\"flowId\":\"" + escape(flow.flowId())
                + "\",\"screen\":\"" + escape(flow.screen())
                + "\",\"strutsAction\":\"" + escape(flow.strutsAction())
                + "\",\"actionType\":\"" + escape(flow.actionType())
                + "\",\"ejbBean\":\"" + escape(flow.ejbBean())
                + "\",\"springBean\":\"" + escape(flow.springBean())
                + "\",\"daoMethod\":\"" + escape(flow.daoMethod())
                + "\",\"jdbcType\":\"" + escape(flow.jdbcType())
                + "\",\"operation\":\"" + escape(flow.operation())
                + "\",\"physicalObject\":\"" + escape(flow.physicalObject())
                + "\",\"transaction\":\"" + escape(flow.transaction())
                + "\",\"sourceRefs\":" + toStringArray(flow.sourceRefs())
                + ",\"unresolvedSteps\":" + toStringArray(flow.unresolvedSteps()) + "}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(EndToEndFlowService::escape).toList()) + "\"]";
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

    private record JspNode(String source, List<String> actions) {
    }

    private record ActionNode(String path, String name, String type, String source) {
    }

    private record EjbNode(String name, String implementation, String source) {
    }

    private record SpringNode(String name, String className, String source) {
    }

    private record TransactionNode(String target, List<String> methods, String source) {
    }

    private record LineageNode(String source, String declaringType, String method,
                               String jdbcType, String operation, List<String> tables) {
    }

    private static final class Totals {
        long flows;
        long resolvedVerticalFlows;
        long unresolvedSteps;
    }
}
