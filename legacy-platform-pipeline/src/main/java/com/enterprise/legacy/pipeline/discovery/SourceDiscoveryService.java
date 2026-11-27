package com.enterprise.legacy.pipeline.discovery;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

public final class SourceDiscoveryService {
    private static final String CHECKPOINT_SUFFIX = ".discovery-checkpoint.json";
    private static final String JSONL_SUFFIX = ".sources.jsonl";
    private final Predicate<Path> excludedDirectory;

    public SourceDiscoveryService() {
        this(path -> {
            String name = path.getFileName().toString();
            return name.equals(".git") || name.equals(".svn")
                    || name.equals("target") || name.equals("build")
                    || name.equals("node_modules") || name.equals(".idea");
        });
    }

    public SourceDiscoveryService(Predicate<Path> excludedDirectory) {
        this.excludedDirectory = excludedDirectory;
    }

    public SourceDiscoveryResult discover(Path root, Path outputDirectory) throws IOException {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        if (!Files.isDirectory(normalizedRoot)) {
            throw new IllegalArgumentException("Source root is not a directory: " + normalizedRoot);
        }
        Files.createDirectories(outputDirectory);
        Path normalizedOutput = outputDirectory.toAbsolutePath().normalize();

        String rootName = normalizedRoot.getFileName().toString();
        Path checkpoint = outputDirectory.resolve(rootName + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(rootName + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();

        DiscoveryTotals totals = new DiscoveryTotals();

        try (var walk = Files.walk(normalizedRoot);
             BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                     StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            var files = walk.filter(Files::isRegularFile)
                    .filter(path -> !path.toAbsolutePath().normalize().startsWith(normalizedOutput))
                    .filter(path -> !isExcluded(normalizedRoot, path));

            for (Path path : (Iterable<Path>) files::iterator) {
                totals.scanned++;
                SourceKind kind = classify(path);
                long size = Files.size(path);
                String sha256 = kind == SourceKind.OTHER ? "" : hashFile(path);
                String relative = relativePath(normalizedRoot, path);
                String change = prior.get(relative) != null && prior.get(relative).equals(sha256)
                        ? "UNCHANGED" : "CHANGED";

                current.put(relative, sha256);
                if ("CHANGED".equals(change)) {
                    totals.changed++;
                } else {
                    totals.unchanged++;
                }

                long loc = kind.isText() ? countLoc(path) : 0;
                long complexity = kind == SourceKind.JAVA ? estimateCyclomaticComplexity(path) : 0;
                String archiveName = kind == SourceKind.EAR
                        ? path.getFileName().toString().replaceFirst("\\.ear$", "") : null;

                switch (kind) {
                    case JAVA -> totals.javaLoc += loc;
                    case JSP -> totals.jspLoc += loc;
                    case XML -> totals.xmlLoc += loc;
                    case SQL -> totals.sqlLoc += loc;
                    case DDL -> totals.ddlLoc += loc;
                    case EAR -> totals.earCount++;
                    case WAR -> totals.warCount++;
                    case JAR -> totals.jarCount++;
                    default -> { }
                }

                writer.write(toJson(SourceRecord.newRecord(normalizedRoot, path, kind, sha256,
                        size, loc, complexity, archiveName, change)));
                writer.newLine();
                writeCheckpoint(checkpoint, current);
            }
        }

        writeCheckpoint(checkpoint, current);
        return new SourceDiscoveryResult(totals.scanned, totals.changed, totals.unchanged,
                totals.javaLoc, totals.jspLoc, totals.xmlLoc, totals.sqlLoc, totals.ddlLoc,
                totals.earCount, totals.warCount, totals.jarCount);
    }

    private boolean isExcluded(Path root, Path path) {
        Path relative = root.relativize(path);
        for (Path segment : relative) {
            if (excludedDirectory.test(segment)) {
                return true;
            }
        }
        return false;
    }

    private Map<String, String> readCheckpoint(Path checkpoint) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(checkpoint)) {
            return values;
        }
        for (String line : Files.readAllLines(checkpoint, StandardCharsets.UTF_8)) {
            int separator = line.indexOf('\t');
            if (separator > 0) {
                values.put(line.substring(0, separator), line.substring(separator + 1));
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

    private String hashFile(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream input = new DigestInputStream(
                    Files.newInputStream(path), digest)) {
                byte[] buffer = new byte[1024 * 1024];
                while (input.read(buffer) != -1) {
                    // Stream in bounded 1 MB chunks.
                }
            }
            byte[] bytes = digest.digest();
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) {
                result.append(Character.forDigit((value >>> 4) & 0xf, 16));
                result.append(Character.forDigit(value & 0xf, 16));
            }
            return result.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private long countLoc(Path path) throws IOException {
        long loc = 0;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.trim().isEmpty()) {
                    loc++;
                }
            }
        } catch (IOException exception) {
            return 0;
        }
        return loc;
    }

    private long estimateCyclomaticComplexity(Path path) throws IOException {
        long complexity = 1;
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                String stripped = line.replaceAll("\\s+", " ").trim();
                if (stripped.matches(".*\\b(if|for|while|case|catch)\\b.*")
                        || stripped.contains("&&")
                        || stripped.contains("||")
                        || stripped.contains("?")) {
                    complexity++;
                }
            }
        } catch (IOException exception) {
            return 0;
        }
        return complexity;
    }

    public static SourceKind classify(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        if (name.endsWith(".java")) return SourceKind.JAVA;
        if (name.endsWith(".jsp") || name.endsWith(".jspx")) return SourceKind.JSP;
        if (name.endsWith(".xml") || name.endsWith(".xmi")) return SourceKind.XML;
        if (name.endsWith(".ddl")) return SourceKind.DDL;
        if (name.endsWith(".sql") || name.endsWith(".db2")) return SourceKind.SQL;
        if (name.endsWith(".ear")) return SourceKind.EAR;
        if (name.endsWith(".war")) return SourceKind.WAR;
        if (name.endsWith(".jar")) return SourceKind.JAR;
        return SourceKind.OTHER;
    }

    private static String relativePath(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private static String toJson(SourceRecord record) {
        StringBuilder json = new StringBuilder();
        json.append("{\"relativePath\":\"").append(escape(record.relativePath()))
                .append("\",\"kind\":\"").append(record.kind())
                .append("\",\"sha256\":\"").append(record.sha256())
                .append("\",\"sizeBytes\":").append(record.sizeBytes())
                .append(",\"loc\":").append(record.loc())
                .append(",\"cyclomaticComplexity\":").append(record.cyclomaticComplexity());
        if (record.archiveName() != null) {
            json.append(",\"archiveName\":\"").append(escape(record.archiveName())).append('"');
        }
        json.append(",\"change\":\"").append(record.change()).append("\"}");
        return json.toString();
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder();
        for (char character : value.toCharArray()) {
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\t' -> escaped.append("\\t");
                case '\r' -> escaped.append("\\r");
                case '\n' -> escaped.append("\\n");
                default -> escaped.append(character);
            }
        }
        return escaped.toString();
    }

    private static final class DiscoveryTotals {
        long scanned;
        long changed;
        long unchanged;
        long javaLoc;
        long jspLoc;
        long xmlLoc;
        long sqlLoc;
        long ddlLoc;
        long earCount;
        long warCount;
        long jarCount;
    }
}
