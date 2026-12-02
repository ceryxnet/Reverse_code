package com.enterprise.discovery.parser.java.flow;

import com.enterprise.discovery.common.checkpoint.Sha256;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class EndToEndFlowCorrelator {
    public EndToEndFlowSummary correlate(Path inputDirectory,
                                         Path outputJsonl) throws IOException {
        List<String> web = readJsonl(inputDirectory, Set.of("web-output.jsonl",
                ".web-facts.jsonl", "struts"));
        List<String> ejb = readJsonl(inputDirectory, Set.of(".ejb-output.jsonl",
                ".ejb-jndi-output.jsonl", "ejb"));
        List<String> spring = readJsonl(inputDirectory, Set.of(".spring-output.jsonl",
                "spring"));
        List<String> lineage = readJsonl(inputDirectory, Set.of(".db2-lineage-output.jsonl",
                "lineage"));
        List<String> callGraph = readJsonl(inputDirectory, Set.of("callgraph", "call-graph"));

        List<ActionNode> actions = extractActions(web);
        List<JndiNode> ejbs = extractEjbs(ejb);
        List<SpringNode> springNodes = extractSpring(spring);
        List<LineageNode> queries = extractLineage(lineage);
        Map<String, Set<String>> serviceHints = extractServiceHints(callGraph);

        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long resolved = 0;
        long unresolved = 0;
        List<EndToEndFlowArtifact> flows = new ArrayList<>();
        for (ActionNode action : actions) {
            Set<String> hints = serviceHints.getOrDefault(action.actionType(), Set.of());
            List<ServiceResolution> resolutions = matchServices(
                    ejbs, springNodes, action, hints);
            for (ServiceResolution resolution : resolutions) {
                List<LineageNode> matchingQueries = matchQueries(
                        queries, resolution.ejb(), resolution.spring(),
                        action, resolution.hints());
                if (matchingQueries.isEmpty()) matchingQueries = List.of(new LineageNode(
                        "", "", "", "", "", ""));
                for (LineageNode query : matchingQueries) {
                List<String> refs = new ArrayList<>();
                List<String> unresolvedSteps = new ArrayList<>();
                if (!action.source().isBlank()) refs.add(action.source());
                else unresolvedSteps.add("JSP");
                if (!action.actionType().isBlank()) refs.add(action.actionType());
                else unresolvedSteps.add("STRUTS_ACTION");
                if (resolution.ejb() != null) refs.add(resolution.ejb().source());
                if (resolution.spring() != null) refs.add(resolution.spring().source());
                if (resolution.ejb() == null && resolution.spring() == null) {
                    unresolvedSteps.add("EJB_OR_SPRING");
                }
                if (!query.source().isBlank()) refs.add(query.source());
                else unresolvedSteps.add("DAO_DB2");
                if (!query.table().isBlank()) refs.add(query.table());

                String physical = query.table();
                String transaction = resolution.spring() == null ? "UNKNOWN" : "PROPAGATING";
                String key = action.path() + "|" + action.actionType() + "|" + physical
                        + "|" + query.method();
                EndToEndFlowArtifact flow = new EndToEndFlowArtifact(
                        Sha256.hash(key),
                        action.screen(),
                        action.path(),
                        action.actionType(),
                        action.presentationType(),
                        action.servletName(),
                        resolution.ejb() == null ? "" : resolution.ejb().name(),
                        resolution.spring() == null ? "" : resolution.spring().name(),
                        query.method(),
                        query.jdbcType(),
                        query.operation(),
                        physical,
                        transaction,
                        distinct(refs),
                        distinct(unresolvedSteps),
                        Sha256.hash(key));
                flows.add(flow);
                if (unresolvedSteps.isEmpty()) resolved++;
                else unresolved += unresolvedSteps.size();
                }
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (EndToEndFlowArtifact flow : flows) {
                writer.write(toJson(flow));
                writer.newLine();
            }
        }
        return new EndToEndFlowSummary(web.size(), ejb.size(), spring.size(),
                lineage.size(), flows.size(), resolved, unresolved, 0);
    }

    private List<ActionNode> extractActions(List<String> web) {
        Map<String, ActionNode> actions = new LinkedHashMap<>();
        for (String fact : web) {
            boolean servlet = fact.contains("\"kind\":\"SERVLET\"");
            if (!servlet && !fact.contains("\"actionPath\"") && !fact.contains("\"strutsAction\"")
                    && !(fact.contains("\"kind\":\"STRUTS_ACTION\"")
                    && fact.contains("\"path\""))) continue;
            ActionNode action = servlet
                    ? new ActionNode(
                            firstArrayValue(fact, "urlPatterns"),
                            field(fact, "servletName"),
                            field(fact, "servletClass"),
                            field(fact, "servletName"),
                            field(fact, "sourceFile"),
                            "SERVLET",
                            field(fact, "servletName"))
                    : new ActionNode(
                            firstField(fact, "actionPath", "path"),
                            firstField(fact, "actionName", "name"),
                            firstField(fact, "actionType", "type"),
                            field(fact, "sourceFile"),
                            field(fact, "sourceFile"),
                            "STRUTS_ACTION",
                            "");
            String key = action.presentationType() + ":" + action.actionType();
            ActionNode previous = actions.get(key);
            if (previous == null || (previous.path().isBlank() && !action.path().isBlank())) {
                actions.put(key, action);
            }
        }
        return List.copyOf(actions.values());
    }

    private List<JndiNode> extractEjbs(List<String> ejbFacts) {
        List<JndiNode> ejbs = new ArrayList<>();
        for (String fact : ejbFacts) {
            if (!fact.contains("\"ejbName\"")) continue;
            ejbs.add(new JndiNode(field(fact, "ejbName"),
                    field(fact, "implementationType"),
                    field(fact, "sourceFile")));
        }
        return ejbs;
    }

    private List<SpringNode> extractSpring(List<String> springFacts) {
        List<SpringNode> nodes = new ArrayList<>();
        for (String fact : springFacts) {
            if (!fact.contains("\"beanName\"")) continue;
            nodes.add(new SpringNode(field(fact, "beanName"),
                    field(fact, "beanClass"),
                    field(fact, "sourceFile")));
        }
        return nodes;
    }

    private List<LineageNode> extractLineage(List<String> lineageFacts) {
        List<LineageNode> nodes = new ArrayList<>();
        for (String fact : lineageFacts) {
            if (!fact.contains("\"kind\":\"DB2_QUERY\"")) continue;
            nodes.add(new LineageNode(
                    field(fact, "sourceFile"),
                    field(fact, "declaringType"),
                    field(fact, "declaringMethod"),
                    field(fact, "jdbcType"),
                    field(fact, "operation"),
                    firstArrayValue(fact, "tables")));
        }
        return nodes;
    }

    private JndiNode matchEjb(List<JndiNode> ejbs, ActionNode action,
                              Set<String> hints) {
        for (JndiNode ejb : ejbs) {
            if (action.actionType().contains(simpleName(ejb.type()))
                    || action.actionName().equals(ejb.name())
                    || semanticName(action.actionName()).equals(semanticName(ejb.name()))
                    || semanticName(action.path()).equals(semanticName(ejb.name()))
                    || semanticName(action.actionType()).equals(semanticName(ejb.type()))) return ejb;
        }
        for (String hint : hints) {
            JndiNode match = strongestEjbMatch(ejbs, hint);
            if (match != null) return match;
        }
        return null;
    }

    private SpringNode matchSpring(List<SpringNode> springNodes, ActionNode action,
                                   Set<String> hints) {
        for (SpringNode spring : springNodes) {
            if (action.actionType().contains(simpleName(spring.type()))
                    || action.actionName().toLowerCase().contains(
                    spring.name().toLowerCase())
                    || semanticName(action.actionName()).equals(semanticName(spring.name()))
                    || semanticName(action.path()).equals(semanticName(spring.name()))) return spring;
        }
        for (String hint : hints) {
            for (SpringNode spring : springNodes) {
                if (namesOverlap(hint, spring.name())
                        || namesOverlap(hint, spring.type())) return spring;
            }
        }
        return null;
    }

    private List<ServiceResolution> matchServices(
            List<JndiNode> ejbs, List<SpringNode> springNodes,
            ActionNode action, Set<String> hints) {
        List<ServiceResolution> matches = new ArrayList<>();
        Set<String> dedupe = new LinkedHashSet<>();
        for (String hint : hints) {
            Set<String> currentHint = Set.of(hint);
            JndiNode ejb = strongestEjbMatch(ejbs, hint);
            SpringNode spring = null;
            for (SpringNode candidate : springNodes) {
                if (namesOverlap(hint, candidate.name())
                        || namesOverlap(hint, candidate.type())) {
                    spring = candidate;
                    break;
                }
            }
            if (ejb == null && spring == null) continue;
            String key = (ejb == null ? "" : ejb.name()) + "|"
                    + (spring == null ? "" : spring.name());
            if (dedupe.add(key)) matches.add(new ServiceResolution(
                    ejb, spring, currentHint));
        }
        if (matches.isEmpty()) {
            matches.add(new ServiceResolution(
                    matchEjb(ejbs, action, hints),
                    matchSpring(springNodes, action, hints),
                    hints));
        }
        return matches;
    }

    private List<LineageNode> matchQueries(List<LineageNode> queries,
                                           JndiNode ejb,
                                           SpringNode spring,
                                           ActionNode action,
                                           Set<String> hints) {
        List<LineageNode> matches = new ArrayList<>();
        for (LineageNode query : queries) {
            if (ejb != null && query.type().contains(simpleName(ejb.type()))) matches.add(query);
            else if (spring != null && query.type().contains(simpleName(spring.type()))) matches.add(query);
            else if (hints.stream().anyMatch(hint ->
                    namesOverlap(hint, query.type())
                            || namesOverlap(hint, query.method()))) {
                matches.add(query);
            }
        }
        return matches;
    }

    private Map<String, Set<String>> extractServiceHints(List<String> callGraphFacts) {
        Map<String, Set<String>> result = new LinkedHashMap<>();
        for (String fact : callGraphFacts) {
            if (!fact.contains("\"kind\":\"CALL_EDGE\"")) continue;
            String caller = field(fact, "callerType");
            String method = field(fact, "calleeMethod");
            if (!method.startsWith("create")) continue;
            if (!method.endsWith("Business") && !method.endsWith("Service")
                    && !method.endsWith("Delegate") && !method.endsWith("Data")) continue;
            String hint = method.substring("create".length());
            if (!hint.isBlank()) {
                result.computeIfAbsent(caller, ignored -> new LinkedHashSet<>())
                        .add(hint);
            }
        }
        return result;
    }

    private JndiNode strongestEjbMatch(List<JndiNode> ejbs, String hint) {
        JndiNode best = null;
        int bestScore = 0;
        for (JndiNode ejb : ejbs) {
            int score = Math.max(overlapScore(hint, ejb.name()),
                    overlapScore(hint, ejb.type()));
            if (score > bestScore) {
                bestScore = score;
                best = ejb;
            }
        }
        return bestScore > 0 ? best : null;
    }

    private static boolean namesOverlap(String left, String right) {
        return overlapScore(left, right) > 0;
    }

    private static int overlapScore(String left, String right) {
        String leftName = semanticName(left);
        String rightName = semanticName(right);
        if (leftName.isBlank() || rightName.isBlank()) return 0;
        if (leftName.equals(rightName)) return leftName.length() + 10;
        int shorter = Math.min(leftName.length(), rightName.length());
        String prefix = leftName.substring(0, Math.min(8, leftName.length()));
        String rightPrefix = rightName.substring(0, Math.min(8, rightName.length()));
        if (leftName.contains(rightName) || rightName.contains(leftName)) return shorter;
        if (prefix.length() >= 4 && rightPrefix.length() >= 4
                && (prefix.equals(rightPrefix)
                || prefix.contains(rightPrefix) || rightPrefix.contains(prefix))) {
            return Math.min(prefix.length(), rightPrefix.length());
        }
        return 0;
    }

    private List<String> readJsonl(Path input, Set<String> suffixHints) throws IOException {
        List<String> facts = new ArrayList<>();
        try (var paths = Files.walk(input)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                boolean hinted = suffixHints.stream().anyMatch(hint ->
                        path.getFileName().toString().toLowerCase().contains(hint.toLowerCase()));
                if (!hinted) continue;
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (!line.isBlank()) facts.add(line);
                    }
                }
            }
        }
        return facts;
    }

    private static String simpleName(String value) {
        int separator = value.lastIndexOf('.');
        return separator >= 0 ? value.substring(separator + 1) : value;
    }

    private static String semanticName(String value) {
        String simple = simpleName(value)
                .replaceAll("(?i)action$", "")
                .replaceAll("(?i)(controllerbean|controller|service|business|bean)$", "")
                .replaceAll("[^A-Za-z0-9]", "")
                .toLowerCase(java.util.Locale.ROOT);
        return simple.endsWith("s") ? simple.substring(0, simple.length() - 1) : simple;
    }

    private static List<String> distinct(List<String> values) {
        Set<String> result = new LinkedHashSet<>();
        for (String value : values) if (!value.isBlank()) result.add(value);
        return List.copyOf(result);
    }

    private static String field(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"([^\"]*)\"")
                .matcher(line);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static String firstField(String line, String... names) {
        for (String name : names) {
            String value = field(line, name);
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private static String firstArrayValue(String line, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\\[(.*?)\\]")
                .matcher(line);
        if (!matcher.find()) return "";
        Matcher values = Pattern.compile("\"([^\"]+)\"").matcher(matcher.group(1));
        return values.find() ? values.group(1) : "";
    }

    private static String toJson(EndToEndFlowArtifact flow) {
        return "{\"kind\":\"E2E_FLOW\",\"flowId\":\"" + escape(flow.flowId())
                + "\",\"screen\":\"" + escape(flow.screen())
                + "\",\"strutsAction\":\"" + escape(flow.strutsAction())
                + "\",\"actionType\":\"" + escape(flow.actionType())
                + "\",\"presentationType\":\"" + escape(flow.presentationType())
                + "\",\"servletName\":\"" + escape(flow.servletName())
                + "\",\"ejbBean\":\"" + escape(flow.ejbBean())
                + "\",\"springBean\":\"" + escape(flow.springBean())
                + "\",\"daoMethod\":\"" + escape(flow.daoMethod())
                + "\",\"jdbcType\":\"" + escape(flow.jdbcType())
                + "\",\"operation\":\"" + escape(flow.operation())
                + "\",\"physicalObject\":\"" + escape(flow.physicalObject())
                + "\",\"transactionInfo\":\"" + escape(flow.transactionInfo())
                + "\",\"sourceRefs\":" + toArray(flow.sourceRefs())
                + ",\"unresolvedSteps\":" + toArray(flow.unresolvedSteps())
                + ",\"sha256\":\"" + escape(flow.sha256()) + "\"}";
    }

    private static String toArray(List<String> values) {
        if (values.isEmpty()) return "[]";
        return "[\"" + String.join("\",\"", values.stream()
                .map(EndToEndFlowCorrelator::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private record ActionNode(String path, String actionName, String actionType,
                              String screen, String source, String presentationType,
                              String servletName) {
    }

    private record JndiNode(String name, String type, String source) {
    }

    private record SpringNode(String name, String type, String source) {
    }

    private record LineageNode(String source, String type, String method,
                               String jdbcType, String operation, String table) {
    }

    private record ServiceResolution(JndiNode ejb, SpringNode spring,
                                     Set<String> hints) {
    }
}
