package com.enterprise.legacy.rag;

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
    private static final Pattern FIELD = Pattern.compile(
            "\"([^\"]+)\":\"([^\"]*)\"");

    public RagResult query(Path inputDirectory, String query, int limit) throws IOException {
        if (query == null || query.isBlank()) {
            throw new IllegalArgumentException("query must not be blank");
        }
        if (!Files.isDirectory(inputDirectory)) {
            throw new IllegalArgumentException("RAG input directory is not a directory");
        }
        int boundedLimit = Math.max(1, Math.min(limit <= 0 ? 5 : limit, 20));
        Set<String> queryTerms = terms(query);
        long documents = 0;
        long totalLength = 0;
        PriorityQueue<ScoredFact> top = new PriorityQueue<>(Comparator.comparingDouble(
                ScoredFact::score));

        try (var paths = Files.walk(inputDirectory)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isBlank()) continue;
                        documents++;
                        Set<String> factTerms = terms(line);
                        totalLength += factTerms.size();
                        double score = bm25(queryTerms, factTerms);
                        if (score <= 0) continue;
                        ScoredFact scored = new ScoredFact(score, path, line);
                        top.offer(scored);
                        if (top.size() > boundedLimit) top.poll();
                    }
                }
            }
        }

        List<ScoredFact> ranked = new ArrayList<>(top);
        ranked.sort(Comparator.comparingDouble(ScoredFact::score).reversed());
        List<RagCitation> citations = new ArrayList<>();
        List<String> matchedFacts = new ArrayList<>();
        Set<String> citedKeys = new LinkedHashSet<>();
        double aggregateScore = 0;

        for (ScoredFact fact : ranked) {
            matchedFacts.add(fact.relativeExcerpt());
            aggregateScore += fact.score();
            citations.addAll(citationsFor(fact, citedKeys));
        }

        if (ranked.isEmpty()) {
            return new RagResult(
                    "No evidence found in the indexed pipeline artifacts.",
                    List.of(),
                    List.of(),
                    0);
        }

        String firstSummary = matchedFacts.getFirst();
        return new RagResult(
                "Evidence match for \"" + query + "\". "
                        + "The strongest indexed artifact is: " + firstSummary,
                List.copyOf(citations),
                List.copyOf(matchedFacts),
                aggregateScore);
    }

    private static double bm25(Set<String> queryTerms, Set<String> factTerms) {
        if (queryTerms.isEmpty() || factTerms.isEmpty()) return 0;
        int matches = 0;
        for (String term : queryTerms) {
            if (factTerms.contains(term)) matches++;
        }
        return matches == 0 ? 0 : ((double) matches / queryTerms.size())
                * factTerms.size();
    }

    private static Set<String> terms(String text) {
        Set<String> terms = new LinkedHashSet<>();
        Matcher matcher = Pattern.compile("[A-Za-z][A-Za-z0-9_.$/-]{2,}")
                .matcher(text.toLowerCase(Locale.ROOT));
        while (matcher.find()) terms.add(matcher.group());
        return terms;
    }

    private static List<RagCitation> citationsFor(ScoredFact fact,
                                                  Set<String> citedKeys) {
        List<RagCitation> citations = new ArrayList<>();
        String sourceFile = field(fact.line(), "sourceFile");
        String javaType = field(fact.line(), "declaringType");
        String method = field(fact.line(), "declaringMethod");
        if (method.isBlank()) method = field(fact.line(), "methodName");
        Integer lineNumber = integerField(fact.line(), "line");
        String db2Object = firstArrayValue(fact.line(), "tables");
        if (db2Object.isBlank()) db2Object = field(fact.line(), "physicalObject");
        String ruleId = field(fact.line(), "id");
        if (ruleId.isBlank()) ruleId = field(fact.line(), "businessKind");
        String artifact = fact.path().toAbsolutePath().normalize().toString();

        String key = sourceFile + "|" + javaType + "|" + method + "|"
                + lineNumber + "|" + db2Object + "|" + ruleId;
        if (!citedKeys.contains(key)) {
            citedKeys.add(key);
            citations.add(new RagCitation(
                    sourceFile.isBlank() ? null : sourceFile,
                    javaType.isBlank() ? null : javaType,
                    method.isBlank() ? null : method,
                    lineNumber,
                    db2Object.isBlank() ? null : db2Object,
                    ruleId.isBlank() ? null : ruleId,
                    artifact));
        }

        for (String sourceRef : arrayValues(fact.line(), "sourceRefs")) {
            String expandedKey = "ref|" + sourceRef;
            if (citedKeys.add(expandedKey)) {
                citations.add(new RagCitation(
                        sourceRef, null, null, null, null, null, artifact));
            }
        }
        return citations;
    }

    private static String field(String json, String name) {
        Matcher matcher = Pattern.compile(
                        "\"" + Pattern.quote(name) + "\":\"([^\"]*)\"")
                .matcher(json);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static Integer integerField(String json, String name) {
        Matcher matcher = Pattern.compile(
                        "\"" + Pattern.quote(name) + "\":([0-9]+)")
                .matcher(json);
        return matcher.find() ? Integer.parseInt(matcher.group(1)) : null;
    }

    private static String firstArrayValue(String json, String name) {
        List<String> values = arrayValues(json, name);
        return values.isEmpty() ? "" : values.getFirst();
    }

    private static List<String> arrayValues(String json, String name) {
        Matcher matcher = Pattern.compile(
                        "\"" + Pattern.quote(name) + "\":\\[(.*?)\\]")
                .matcher(json);
        if (!matcher.find()) return List.of();
        Matcher values = Pattern.compile("\"([^\"]+)\"").matcher(matcher.group(1));
        List<String> result = new ArrayList<>();
        while (values.find()) result.add(values.group(1));
        return result;
    }

    private record ScoredFact(double score, Path path, String line) {
        String relativeExcerpt() {
            String excerpt = line.replaceAll("\\s+", " ").trim();
            return excerpt.length() <= 500 ? excerpt : excerpt.substring(0, 500);
        }
    }
}
