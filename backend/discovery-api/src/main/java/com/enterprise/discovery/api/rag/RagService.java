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
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        int boundedLimit = Math.max(1, Math.min(limit <= 0 ? 5 : limit, 20));
        Set<String> queryTerms = terms(query);
        PriorityQueue<ScoredFact> top = new PriorityQueue<>(Comparator.comparingDouble(
                ScoredFact::score));
        if (Files.isDirectory(inputDirectory)) {
            try (var paths = Files.walk(inputDirectory)) {
                for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                        .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                    try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                        String line;
                        while ((line = reader.readLine()) != null) {
                            if (line.isBlank()) continue;
                            double score = bm25(queryTerms, terms(line));
                            if (score <= 0) continue;
                            top.offer(new ScoredFact(score, path, line));
                            if (top.size() > boundedLimit) top.poll();
                        }
                    }
                }
            }
        }
        List<ScoredFact> ranked = new ArrayList<>(top);
        ranked.sort(Comparator.comparingDouble(ScoredFact::score).reversed());
        if (ranked.isEmpty()) {
            return new RagResponse("No evidence found in the indexed pipeline artifacts.",
                    List.of(), List.of(), 0);
        }
        double totalScore = 0;
        List<String> facts = new ArrayList<>();
        Set<String> citationKeys = new LinkedHashSet<>();
        List<RagCitation> citations = new ArrayList<>();
        for (ScoredFact fact : ranked) {
            totalScore += fact.score();
            facts.add(fact.excerpt());
            addCitations(fact, citationKeys, citations);
        }
        return new RagResponse("Evidence match for \"" + query + "\".",
                citations, facts, totalScore);
    }

    private static double bm25(Set<String> queryTerms, Set<String> factTerms) {
        int matches = 0;
        for (String term : queryTerms) if (factTerms.contains(term)) matches++;
        return matches == 0 ? 0 : ((double) matches / queryTerms.size()) * factTerms.size();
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
            if (keys.add("ref|" + sourceRef)) {
                citations.add(new RagCitation(sourceRef, null, null, null,
                        null, null, fact.path().toString()));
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
        String excerpt() {
            String excerpt = line.replaceAll("\\s+", " ").trim();
            return excerpt.length() <= 500 ? excerpt : excerpt.substring(0, 500);
        }
    }
}
