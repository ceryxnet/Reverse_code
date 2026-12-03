package com.enterprise.discovery.api.rag;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class RagService {
    private final Path inputDirectory;

    public RagService(@Value("${discovery.rag.input-directory:./rag-output}") String inputDirectory) {
        this.inputDirectory = Path.of(inputDirectory);
    }

    public RagResponse query(String query, int limit) throws IOException {
        return query(query, "", limit, 0);
    }

    public RagResponse query(String query, int limit, int offset) throws IOException {
        return query(query, "", limit, offset);
    }

    public RagResponse query(
            String query, String repository, int limit, int offset) throws IOException {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        int boundedLimit = Math.max(1, Math.min(limit <= 0 ? 5 : limit, 20));
        int boundedOffset = Math.max(0, offset);
        int candidateCount = Math.min(200, boundedOffset + boundedLimit);
        Set<String> queryTerms = terms(query);
        PriorityQueue<ScoredFact> top = new PriorityQueue<>(Comparator.comparingDouble(
                ScoredFact::score));
        int totalMatches = 0;
        Path repositoryDirectory = repositoryDirectory(repository);
        if (Files.isDirectory(repositoryDirectory)) {
            try (var paths = Files.walk(repositoryDirectory)) {
                for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                        .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                    try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.isBlank()) continue;
                            double score = score(queryTerms, line, terms(line));
                            if (score <= 0) continue;
                            totalMatches++;
                            top.offer(new ScoredFact(score, path, line));
                            if (top.size() > candidateCount) top.poll();
                        }
                    }
                }
            }
        }
        List<ScoredFact> ranked = new ArrayList<>(top);
        ranked.sort(Comparator.comparingDouble(ScoredFact::score).reversed());
        if (ranked.isEmpty()) {
            return new RagResponse("No evidence found in the indexed pipeline artifacts.",
                    List.of(), List.of(), 0, 0, boundedOffset,
                    boundedLimit);
        }

        int total = Math.min(totalMatches, 200);
        if (boundedOffset >= ranked.size()) {
            return new RagResponse("No additional evidence for \"" + query + "\".",
                    List.of(), List.of(), 0, total, boundedOffset,
                    boundedLimit);
        }
        int end = Math.min(ranked.size(), boundedOffset + boundedLimit);
        List<ScoredFact> page = ranked.subList(boundedOffset, end);
        double totalScore = 0;
        List<String> facts = new ArrayList<>();
        Set<String> citationKeys = new LinkedHashSet<>();
        List<RagCitation> citations = new ArrayList<>();
        for (ScoredFact fact : page) {
            totalScore += fact.score();
            facts.add(fact.line());
            addCitations(fact, citationKeys, citations);
        }
        return new RagResponse("Evidence match for \"" + query + "\".",
                citations, facts, totalScore, total, boundedOffset,
                boundedLimit);
    }

    private Path repositoryDirectory(String repository) {
        if (repository == null || repository.isBlank()) return inputDirectory;
        Path name = Path.of(repository);
        if (name.isAbsolute() || name.getNameCount() != 1
                || ".".equals(repository) || "..".equals(repository)) {
            return inputDirectory.resolve("__invalid_repository__");
        }
        return inputDirectory.resolve(repository + "_DISCOVER").normalize();
    }

    private static double score(
            Set<String> queryTerms, String line, Set<String> factTerms) {
        int matches = 0;
        int exactOccurrences = 0;
        String lower = line.toLowerCase(Locale.ROOT);
        for (String term : queryTerms) {
            if (!factTerms.contains(term)) continue;
            matches++;
            exactOccurrences += occurrences(lower, term);
        }
        if (matches == 0) return 0;
        String kind = field(line, "kind");
        double priority = switch (kind) {
            case "DB2_QUERY", "CRUD_MATRIX", "SEMANTIC_FINDING" -> 1_000_000;
            case "BUSINESS_CONCEPT", "E2E_FLOW", "DDD_FACT" -> 100_000;
            case "CALL_EDGE" -> 10_000;
            default -> 1;
        };
        double coverage = (double) matches / queryTerms.size();
        double lengthPenalty = Math.min(1.0, 5_000.0 / Math.max(line.length(), 1));
        return priority + (coverage * 100_000) + exactOccurrences
                + (lengthPenalty * 100);
    }

    private static int occurrences(String text, String value) {
        int count = 0;
        int index = 0;
        while ((index = text.indexOf(value, index)) >= 0) {
            count++;
            index += value.length();
        }
        return count;
    }

    private static Set<String> terms(String value) {
        Set<String> terms = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile("[A-Za-z][A-Za-z0-9_.$/-]{2,}")
                .matcher(value.toLowerCase(Locale.ROOT));
        while (matcher.find()) terms.add(matcher.group());
        return terms;
    }

    private static void addCitations(ScoredFact fact, Set<String> keys,
                                     List<RagCitation> citations) {
        String source = field(fact.line(), "sourceFile");
        String javaType = field(fact.line(), "declaringType");
        String method = field(fact.line(), "declaringMethod");
        if (method.isBlank()) method = field(fact.line(), "methodName");
        Integer line = integerField(fact.line(), "line");
        if (line == null) line = integerField(fact.line(), "lineNumber");
        String db2 = firstArrayValue(fact.line(), "tables");
        if (db2.isBlank()) db2 = field(fact.line(), "physicalObject");
        String rule = field(fact.line(), "ruleId");
        if (rule.isBlank()) rule = field(fact.line(), "id");
        String key = source + "|" + javaType + "|" + method + "|" + line
                + "|" + db2 + "|" + rule;
        if (!source.isBlank() && keys.add(key)) {
            citations.add(new RagCitation(
                    source, javaType.isBlank() ? null : javaType,
                    method.isBlank() ? null : method, line,
                    db2.isBlank() ? null : db2,
                    rule.isBlank() ? null : rule,
                    fact.path().toAbsolutePath().normalize().toString()));
        }
        for (String sourceRef : arrayValues(fact.line(), "sourceRefs")) {
            boolean samePrimarySource = sourceRef.equals(source);
            if (!samePrimarySource && keys.add("ref|" + sourceRef)) {
                citations.add(new RagCitation(sourceRef, null, null, null,
                        null, null, fact.path().toString()));
            }
        }
        for (String evidenceRef : arrayValues(fact.line(), "evidenceRefs")) {
            boolean samePrimarySource = evidenceRef.equals(source);
            if (!samePrimarySource && keys.add("evidence|" + evidenceRef)) {
                        citations.add(new RagCitation(
                                evidenceRef, null, null, null, null, null,
                                fact.path().toString()));
            }
        }
    }

    private static String field(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\"([^\"]*)\"")
                .matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static Integer integerField(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":([0-9]+)")
                .matcher(json);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : null;
    }

    private static String firstArrayValue(String json, String name) {
        List<String> values = arrayValues(json, name);
        return values.isEmpty() ? "" : values.getFirst();
    }

    private static List<String> arrayValues(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + Pattern.quote(name) + "\":\\[(.*?)\\]")
                .matcher(json);
        if (!matcher.find()) return List.of();
        Matcher values = Pattern.compile("\"([^\"]+)\"").matcher(matcher.group(1));
        List<String> result = new ArrayList<>();
        while (values.find()) result.add(values.group(1));
        return result;
    }

    private record ScoredFact(double score, Path path, String line) {
    }
}
