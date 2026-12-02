package com.enterprise.discovery.pipeline.core;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.enterprise.discovery.common.model.FileStatus;
import com.enterprise.discovery.common.model.ModuleType;
import com.enterprise.discovery.common.model.SourceFileRecord;
import com.enterprise.discovery.common.model.SourceType;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.sql.DataSource;

public final class SourceDiscoveryScanner {
    private static final int BATCH_SIZE = 1000;
    private final DataSource dataSource;
    private final ObjectMapper objectMapper;

    public SourceDiscoveryScanner(DataSource dataSource, ObjectMapper objectMapper) {
        this.dataSource = dataSource;
        this.objectMapper = objectMapper;
    }

    public SourceDiscoverySummary scan(Path repositoryRoot, Path reportPath) throws IOException, SQLException {
        if (!Files.isDirectory(repositoryRoot)) {
            throw new IllegalArgumentException("Repository root is not a directory");
        }
        String repositoryKey = repositoryRoot.toAbsolutePath().normalize()
                .getFileName().toString();
        Map<String, String> previous = readPreviousHashes(repositoryKey);
        Map<String, SourceFileRecord> current = new LinkedHashMap<>();

        Files.walkFileTree(repositoryRoot, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (isExcluded(repositoryRoot, file)) return FileVisitResult.CONTINUE;
                String relative = repositoryRoot.relativize(file).toString().replace('\\', '/');
                SourceType type = classify(file);
                String sha256 = Sha256.hash(file);
                LocMetrics loc = locMetrics(file, type);
                EarMembership membership = earMembership(repositoryRoot, file);
                String prior = previous.get(relative);
                FileStatus status = prior == null ? FileStatus.NEW
                        : prior.equals(sha256) ? FileStatus.UNCHANGED : FileStatus.MODIFIED;
                current.put(relative, SourceFileRecord.withoutDatabaseId(
                        relative, type, membership.moduleType(), membership.earName(),
                        sha256, attrs.size(), loc.total(), loc.code(), loc.comments(), status));
                return FileVisitResult.CONTINUE;
            }
        });

        for (String deleted : previous.keySet()) {
            if (!current.containsKey(deleted)) {
                current.put(deleted, SourceFileRecord.withoutDatabaseId(
                        deleted, SourceType.OTHER, ModuleType.UNKNOWN, null,
                        previous.get(deleted), 0, 0, 0, 0, FileStatus.DELETED));
            }
        }

        persistBatch(repositoryKey, current.values());
        markDeleted(repositoryKey, current);
        writeSummary(reportPath, current);
        return summarize(current);
    }

    private Map<String, String> readPreviousHashes(String repositoryKey) throws SQLException {
        Map<String, String> hashes = new HashMap<>();
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "SELECT relative_path, sha256 FROM source_files WHERE repository_key=?")) {
            statement.setString(1, repositoryKey);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    hashes.put(result.getString("relative_path"),
                            result.getString("sha256"));
                }
            }
        }
        return hashes;
    }

    private void persistBatch(String repositoryKey,
                              Iterable<SourceFileRecord> records) throws SQLException {
        List<SourceFileRecord> batch = new ArrayList<>(BATCH_SIZE);
        for (SourceFileRecord record : records) {
            batch.add(record);
            if (batch.size() == BATCH_SIZE) {
                upsertBatch(repositoryKey, batch);
                batch.clear();
            }
        }
        if (!batch.isEmpty()) upsertBatch(repositoryKey, batch);
    }

    private void upsertBatch(String repositoryKey,
                             List<SourceFileRecord> records) throws SQLException {
        String updateSql = """
                UPDATE source_files SET source_type=?, module_type=?, ear_name=?,
                    sha256=?, size_bytes=?, total_lines=?, code_lines=?, comment_lines=?,
                    status=?, updated_at=CURRENT_TIMESTAMP
                WHERE repository_key=? AND relative_path=?
                """;
        String insertSql = """
                INSERT INTO source_files
                    (repository_key, relative_path, source_type, module_type, ear_name, sha256,
                     size_bytes, total_lines, code_lines, comment_lines, status)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement update = connection.prepareStatement(updateSql);
                 PreparedStatement insert = connection.prepareStatement(insertSql)) {
                for (SourceFileRecord record : records) {
                    update.setString(1, record.sourceType().name());
                    update.setString(2, record.moduleType().name());
                    update.setString(3, record.earName());
                    update.setString(4, record.sha256());
                    update.setLong(5, record.sizeBytes());
                    update.setLong(6, record.totalLines());
                    update.setLong(7, record.codeLines());
                    update.setLong(8, record.commentLines());
                    update.setString(9, record.status().name());
                    update.setString(10, repositoryKey);
                    update.setString(11, record.relativePath());
                    if (update.executeUpdate() == 0) {
                        insert.setString(1, repositoryKey);
                        insert.setString(2, record.relativePath());
                        insert.setString(3, record.sourceType().name());
                        insert.setString(4, record.moduleType().name());
                        insert.setString(5, record.earName());
                        insert.setString(6, record.sha256());
                        insert.setLong(7, record.sizeBytes());
                        insert.setLong(8, record.totalLines());
                        insert.setLong(9, record.codeLines());
                        insert.setLong(10, record.commentLines());
                        insert.setString(11, record.status().name());
                        insert.executeUpdate();
                    }
                }
            }
            connection.commit();
        }
    }

    private void markDeleted(String repositoryKey,
                             Map<String, SourceFileRecord> current) throws SQLException {
        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE source_files SET status='DELETED', updated_at=CURRENT_TIMESTAMP "
                             + "WHERE repository_key=? AND relative_path=?")) {
            connection.setAutoCommit(false);
            for (SourceFileRecord record : current.values()) {
                if (record.status() != FileStatus.DELETED) continue;
                statement.setString(1, repositoryKey);
                statement.setString(2, record.relativePath());
                statement.addBatch();
            }
            statement.executeBatch();
            connection.commit();
        }
    }

    private void writeSummary(Path reportPath, Map<String, SourceFileRecord> current) throws IOException {
        Files.createDirectories(reportPath.toAbsolutePath().getParent());
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalFiles", current.size());
        summary.put("newFiles", current.values().stream().filter(r -> r.status() == FileStatus.NEW).count());
        summary.put("modifiedFiles", current.values().stream().filter(r -> r.status() == FileStatus.MODIFIED).count());
        summary.put("unchangedFiles", current.values().stream().filter(r -> r.status() == FileStatus.UNCHANGED).count());
        summary.put("deletedFiles", current.values().stream().filter(r -> r.status() == FileStatus.DELETED).count());
        summary.put("totalLines", current.values().stream().mapToLong(SourceFileRecord::totalLines).sum());
        summary.put("codeLines", current.values().stream().mapToLong(SourceFileRecord::codeLines).sum());
        summary.put("commentLines", current.values().stream().mapToLong(SourceFileRecord::commentLines).sum());
        objectMapper.writerWithDefaultPrettyPrinter().writeValue(reportPath.toFile(), summary);
    }

    private SourceDiscoverySummary summarize(Map<String, SourceFileRecord> current) {
        return new SourceDiscoverySummary(
                current.size(),
                current.values().stream().filter(r -> r.status() == FileStatus.NEW).count(),
                current.values().stream().filter(r -> r.status() == FileStatus.MODIFIED).count(),
                current.values().stream().filter(r -> r.status() == FileStatus.UNCHANGED).count(),
                current.values().stream().filter(r -> r.status() == FileStatus.DELETED).count(),
                current.values().stream().mapToLong(SourceFileRecord::totalLines).sum(),
                current.values().stream().mapToLong(SourceFileRecord::codeLines).sum(),
                current.values().stream().mapToLong(SourceFileRecord::commentLines).sum());
    }

    static SourceType classify(Path file) {
        String name = file.getFileName().toString().toLowerCase();
        if (name.endsWith(".java")) return SourceType.JAVA;
        if (name.endsWith(".jsp") || name.endsWith(".jspx")) return SourceType.JSP;
        if (name.endsWith(".xml")) {
            String lower = name;
            if (lower.contains("struts") || lower.contains("tiles") || lower.contains("validation")) return SourceType.XML_STRUTS;
            if (lower.contains("spring") || lower.contains("context")) return SourceType.XML_SPRING;
            if (lower.contains("ejb")) return SourceType.XML_EJB;
            return SourceType.OTHER;
        }
        if (name.endsWith(".sql") || name.endsWith(".ddl") || name.endsWith(".db2")) return SourceType.SQL_DB2;
        if (name.endsWith(".ear")) return SourceType.EAR;
        if (name.endsWith(".war")) return SourceType.WAR;
        if (name.endsWith(".jar")) return SourceType.JAR;
        if (name.endsWith(".properties")) return SourceType.PROPERTIES;
        if (name.endsWith(".jrxml")) return SourceType.REPORT_TEMPLATE;
        if (name.endsWith(".jasper")) return SourceType.REPORT_COMPILED;
        if (name.endsWith(".js") || name.endsWith(".css")
                || name.endsWith(".scss") || name.endsWith(".less")
                || name.endsWith(".html") || name.endsWith(".htm")) {
            return SourceType.WEB_ASSET;
        }
        if (name.endsWith(".png") || name.endsWith(".jpg")
                || name.endsWith(".jpeg") || name.endsWith(".gif")
                || name.endsWith(".ico") || name.endsWith(".svg")
                || name.endsWith(".bmp")) {
            return SourceType.IMAGE;
        }
        if (name.endsWith(".pdf") || name.endsWith(".doc")
                || name.endsWith(".docx") || name.endsWith(".xls")
                || name.endsWith(".xlsx") || name.endsWith(".odt")) {
            return SourceType.DOCUMENT;
        }
        if (name.endsWith(".ttf") || name.endsWith(".ttc")
                || name.endsWith(".otf") || name.endsWith(".woff")
                || name.endsWith(".woff2")) {
            return SourceType.FONT;
        }
        return SourceType.OTHER;
    }

    private boolean isExcluded(Path root, Path file) {
        Path relative = root.relativize(file);
        for (Path segment : relative) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals(".svn") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")
                    || name.equals(".idea")) return true;
        }
        return false;
    }

    private EarMembership earMembership(Path root, Path file) {
        String name = root.relativize(file).toString().replace('\\', '/').toLowerCase();
        if (name.contains("frontend") || name.contains("fe-ear")) {
            return new EarMembership(ModuleType.FRONTEND_EAR, "frontend-ear");
        }
        for (int ear = 1; ear <= 12; ear++) {
            String marker = "ear" + ear;
            if (name.contains(marker) || name.contains("backend-" + ear)) {
                return new EarMembership(ModuleType.BACKEND_EAR, "ear-" + ear);
            }
        }
        if (name.endsWith(".ear")) {
            String earName = file.getFileName().toString();
            return new EarMembership(ModuleType.BACKEND_EAR, earName);
        }
        return new EarMembership(ModuleType.SHARED, null);
    }

    private LocMetrics locMetrics(Path file, SourceType type) throws IOException {
        if (type == SourceType.EAR || type == SourceType.WAR || type == SourceType.JAR
                || type == SourceType.REPORT_COMPILED
                || type == SourceType.IMAGE || type == SourceType.DOCUMENT
                || type == SourceType.FONT || type == SourceType.OTHER) {
            return new LocMetrics(0, 0, 0);
        }
        long total = 0;
        long code = 0;
        long comments = 0;
        boolean blockComment = false;
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(Files.newInputStream(file), decoder))) {
            String line;
            while ((line = reader.readLine()) != null) {
                total++;
                String trimmed = line.trim();
                if (trimmed.isEmpty()) continue;
                if (blockComment) {
                    comments++;
                    if (trimmed.contains("*/")) blockComment = false;
                    continue;
                }
                if (trimmed.startsWith("/*")) {
                    comments++;
                    if (!trimmed.contains("*/")) blockComment = true;
                    continue;
                }
                if (trimmed.startsWith("//") || trimmed.startsWith("*")
                        || trimmed.startsWith("<!--") || trimmed.startsWith("#")) {
                    comments++;
                } else {
                    code++;
                }
            }
        }
        return new LocMetrics(total, code, comments);
    }

    private record LocMetrics(long total, long code, long comments) {
    }

    private record EarMembership(ModuleType moduleType, String earName) {
    }
}
