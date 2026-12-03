package com.enterprise.discovery.api.rag;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@RestController
@RequestMapping("/api/pipeline")
public class PipelineFactsController {
    private static final Pattern KIND = Pattern.compile("\"kind\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern OBJECT_KIND = Pattern.compile("\"objectKind\"\\s*:\\s*\"([^\"]*)\"");
    private static final Pattern DDD_KIND = Pattern.compile("\"dddKind\"\\s*:\\s*\"([^\"]*)\"");
    private final Path inputDirectory;
    private final Map<Path, FileStats> statsCache = new LinkedHashMap<>();

    private record FileStats(BasicFileAttributes attributes, Map<String, Long> counts) { }

    public PipelineFactsController(
            @Value("${discovery.rag.input-directory:./rag-output}") String inputDirectory) {
        this.inputDirectory = Path.of(inputDirectory);
    }

    @GetMapping("/facts")
    public List<Map<String, Object>> facts(
            @RequestParam(defaultValue = "") String kind,
            @RequestParam(defaultValue = "") String repository,
            @RequestParam(defaultValue = "100") int limit) throws IOException {
        Path repositoryDirectory = repositoryDirectory(repository);
        if (!Files.isDirectory(repositoryDirectory)) return List.of();
        int boundedLimit = Math.max(1, Math.min(limit, 5_000));
        List<Map<String, Object>> result = new ArrayList<>();
        try (var paths = Files.walk(repositoryDirectory)) {
            for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                    .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                if (result.size() >= boundedLimit) break;
                try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                    String line;
                    while ((line = reader.readLine()) != null && result.size() < boundedLimit) {
                        if (line.isBlank()) continue;
                        if (!kind.isBlank() && !line.contains("\"kind\":\"" + kind + "\"")
                                && !line.contains("\"objectKind\":\"" + kind + "\"")) continue;
                        result.add(parseFact(line, path));
                    }
                }
            }
        }
        return result;
    }

    @GetMapping("/stats")
    public synchronized Map<String, Object> stats(
            @RequestParam(defaultValue = "") String repository) throws IOException {
        Map<String, Long> counts = new LinkedHashMap<>();
        Set<Path> seen = new HashSet<>();
        int files = 0;
        Path repositoryDirectory = repositoryDirectory(repository);
        if (Files.isDirectory(repositoryDirectory)) {
            try (var paths = Files.walk(repositoryDirectory)) {
                for (Path path : (Iterable<Path>) paths.filter(Files::isRegularFile)
                        .filter(file -> file.getFileName().toString().endsWith(".jsonl"))::iterator) {
                    files++;
                    seen.add(path);
                    fileStats(path).forEach((kind, count) -> counts.merge(kind, count, Long::sum));
                }
            }
        }
        statsCache.keySet().retainAll(seen);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("jsonlFiles", files);
        result.put("facts", counts);
        return result;
    }

    public Map<String, Object> stats() throws IOException {
        return stats("");
    }

    private Path repositoryDirectory(String repository) {
        if (repository.isBlank()) return inputDirectory;
        Path name = Path.of(repository);
        if (name.isAbsolute() || name.getNameCount() != 1
                || ".".equals(repository) || "..".equals(repository)) {
            return inputDirectory.resolve("__invalid_repository__");
        }
        return inputDirectory.resolve(repository + "_DISCOVER").normalize();
    }

    private Map<String, Long> fileStats(Path path) throws IOException {
        BasicFileAttributes before = Files.readAttributes(path, BasicFileAttributes.class);
        FileStats cached = statsCache.get(path);
        if (cached != null && sameVersion(cached.attributes(), before)) return cached.counts();

        Map<String, Long> counts = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String kind = firstMatch(line, KIND, OBJECT_KIND, DDD_KIND);
                if (!kind.isBlank()) counts.merge(kind, 1L, Long::sum);
            }
        }
        BasicFileAttributes after = Files.readAttributes(path, BasicFileAttributes.class);
        if (sameVersion(before, after)) statsCache.put(path, new FileStats(after, counts));
        else statsCache.remove(path);
        return counts;
    }

    private static boolean sameVersion(BasicFileAttributes first, BasicFileAttributes second) {
        return first.size() == second.size()
                && first.lastModifiedTime().equals(second.lastModifiedTime())
                && java.util.Objects.equals(first.fileKey(), second.fileKey());
    }

    private static String firstMatch(String line, Pattern... patterns) {
        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(line);
            if (matcher.find() && !matcher.group(1).isBlank()) return matcher.group(1);
        }
        return "";
    }

    private static Map<String, Object> parseFact(String line, Path path) {
        Map<String, Object> fact = new LinkedHashMap<>();
        fact.put("kind", firstField(line, "kind", "objectKind", "dddKind"));
        fact.put("conceptKind", stringField(line, "conceptKind"));
        fact.put("functionalArea", stringField(line, "functionalArea"));
        fact.put("description", stringField(line, "description"));
        fact.put("evidenceRefs", arrayFields(line, "evidenceRefs"));
        fact.put("sourceFile", stringField(line, "sourceFile"));
        fact.put("name", firstField(line, "name", "ejbName", "beanName",
                "objectName", "path", "declaringMethod", "methodName",
                "javaMethod",
                "physicalObject"));
        fact.put("table", firstField(line, "physicalObject", "table", "tableName"));
        fact.put("operation", stringField(line, "operation"));
        fact.put("sqlText", stringField(line, "sqlText"));
        fact.put("strutsAction", stringField(line, "strutsAction"));
        fact.put("actionType", stringField(line, "actionType"));
        fact.put("presentationType", stringField(line, "presentationType"));
        fact.put("servletName", stringField(line, "servletName"));
        fact.put("servletClass", stringField(line, "servletClass"));
        fact.put("urlPatterns", arrayFields(line, "urlPatterns"));
        fact.put("lifecycleMethods", arrayFields(line, "lifecycleMethods"));
        fact.put("ejbBean", stringField(line, "ejbBean"));
        fact.put("springBean", stringField(line, "springBean"));
        fact.put("daoMethod", stringField(line, "daoMethod"));
        fact.put("physicalObject", stringField(line, "physicalObject"));
        fact.put("transactionInfo", stringField(line, "transactionInfo"));
        fact.put("artifact", path.toAbsolutePath().normalize().toString());
        fact.put("raw", line);
        return fact;
    }

    private static String firstField(String line, String... names) {
        for (String name : names) {
            String value = stringField(line, name);
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private static List<String> arrayFields(String line, String name) {
        Matcher matcher = Pattern.compile(
                        "\"" + Pattern.quote(name) + "\":\\[(.*?)]")
                .matcher(line);
        if (!matcher.find()) return List.of();
        Matcher values = Pattern.compile("\"([^\"]*)\"")
                .matcher(matcher.group(1));
        List<String> result = new ArrayList<>();
        while (values.find()) result.add(values.group(1));
        return result;
    }

    private static String stringField(String line, String name) {
        Matcher matcher = Pattern.compile(
                        "\"" + Pattern.quote(name) + "\":\"([^\"]*)\"")
                .matcher(line);
        return matcher.find() ? matcher.group(1) : "";
    }
}
