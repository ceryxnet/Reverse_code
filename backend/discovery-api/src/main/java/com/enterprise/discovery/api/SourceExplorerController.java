package com.enterprise.discovery.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@RestController
@RequestMapping("/api/source")
public class SourceExplorerController {
    private static final int MAX_TEXT_BYTES = 2 * 1024 * 1024;
    private final JdbcTemplate jdbcTemplate;
    private final Path repositoryRoot;

    public SourceExplorerController(
            JdbcTemplate jdbcTemplate,
            @Value("${discovery.source.repository:${SOURCE_REPOSITORY:/input/legacy-app}}")
            String repositoryRoot) {
        this.jdbcTemplate = jdbcTemplate;
        this.repositoryRoot = Path.of(repositoryRoot).toAbsolutePath().normalize();
    }

    @GetMapping("/files")
    public Map<String, Object> files(
            @RequestParam(defaultValue = "") String repository,
            @RequestParam(defaultValue = "") String query,
            @RequestParam(defaultValue = "") String type,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "100") int limit) {
        int boundedOffset = Math.max(0, offset);
        int boundedLimit = Math.max(1, Math.min(limit, 500));
        String search = "%" + query.trim().toLowerCase(Locale.ROOT) + "%";
        String normalizedType = type.trim().toUpperCase(Locale.ROOT);
        String repositoryKey = resolveRepository(repository).getFileName().toString();

        List<Object> countParameters = new ArrayList<>();
        StringBuilder where = new StringBuilder(
                " WHERE repository_key = ? AND status <> 'DELETED' "
                        + "AND LOWER(relative_path) LIKE ?");
        countParameters.add(repositoryKey);
        countParameters.add(search);
        if (!normalizedType.isBlank() && !"ALL".equals(normalizedType)) {
            where.append(" AND source_type = ?");
            countParameters.add(normalizedType);
        }

        Long total = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM source_files" + where,
                Long.class, countParameters.toArray());
        List<Map<String, Object>> items = jdbcTemplate.query(
                """
                SELECT relative_path, source_type, size_bytes, total_lines,
                       code_lines, status
                FROM source_files
                """ + where + " ORDER BY relative_path LIMIT ? OFFSET ?",
                (resultSet, rowNumber) -> {
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("path", resultSet.getString("relative_path"));
                    row.put("type", resultSet.getString("source_type"));
                    row.put("sizeBytes", resultSet.getLong("size_bytes"));
                    row.put("totalLines", resultSet.getLong("total_lines"));
                    row.put("codeLines", resultSet.getLong("code_lines"));
                    row.put("status", resultSet.getString("status"));
                    return row;
                }, append(countParameters, boundedLimit, boundedOffset));

        Map<String, Long> types = new LinkedHashMap<>();
        jdbcTemplate.query(
                "SELECT source_type, COUNT(*) AS total FROM source_files "
                        + "WHERE repository_key = ? AND status <> 'DELETED' "
                        + "AND LOWER(relative_path) LIKE ? "
                        + "GROUP BY source_type ORDER BY source_type",
                resultSet -> {
                    types.put(resultSet.getString("source_type"),
                            resultSet.getLong("total"));
                }, repositoryKey, search);

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("total", total == null ? 0L : total);
        response.put("offset", boundedOffset);
        response.put("limit", boundedLimit);
        response.put("items", items);
        response.put("types", types);
        return response;
    }

    @GetMapping("/content")
    public Map<String, Object> content(
            @RequestParam String repository,
            @RequestParam String path) throws IOException {
        Path file = resolve(resolveRepository(repository), path);
        if (!Files.isRegularFile(file)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Source file not found");
        }
        if (Files.size(file) > MAX_TEXT_BYTES) {
            return Map.of(
                    "path", path,
                    "binary", true,
                    "truncated", true,
                    "content", "",
                    "message", "File exceeds the 2 MiB text preview limit");
        }
        if (isBinaryExtension(file)) {
            return Map.of(
                    "path", path,
                    "binary", true,
                    "truncated", false,
                    "content", "",
                    "message", "Binary/archive preview is not supported");
        }

        byte[] bytes;
        try (InputStream input = Files.newInputStream(file)) {
            bytes = input.readAllBytes();
        }
        if (containsBinaryNul(bytes)) {
            return Map.of(
                    "path", path,
                    "binary", true,
                    "truncated", false,
                    "content", "",
                    "message", "Binary file");
        }
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        String text = decoder.decode(ByteBuffer.wrap(bytes)).toString();
        return Map.of(
                "path", path,
                "binary", false,
                "truncated", false,
                "content", text);
    }

    private Path resolveRepository(String repository) {
        if (repository.isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Repository must be selected");
        }
        Path name = Path.of(repository);
        if (name.isAbsolute() || name.getNameCount() != 1
                || "..".equals(repository) || ".".equals(repository)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Repository must be a direct child name");
        }
        Path resolved = repositoryRoot.resolve(name).normalize();
        if (!Files.isDirectory(resolved) || !resolved.startsWith(repositoryRoot)) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Repository not found: " + repository);
        }
        return resolved;
    }

    private Path resolve(Path repositoryDirectory, String relativePath) {
        Path relative = Path.of(relativePath);
        if (relative.isAbsolute()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Source path must be relative");
        }
        Path resolved = repositoryDirectory.resolve(relative).normalize();
        if (!resolved.startsWith(repositoryDirectory)) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Source path escapes repository root");
        }
        return resolved;
    }

    private static Object[] append(List<Object> parameters, Object... values) {
        List<Object> result = new ArrayList<>(parameters);
        for (Object value : values) result.add(value);
        return result.toArray();
    }

    private static boolean isBinaryExtension(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".jar") || name.endsWith(".war")
                || name.endsWith(".ear") || name.endsWith(".class")
                || name.endsWith(".zip") || name.endsWith(".png")
                || name.endsWith(".jpg") || name.endsWith(".jpeg")
                || name.endsWith(".gif") || name.endsWith(".pdf");
    }

    private static boolean containsBinaryNul(byte[] bytes) {
        int checked = Math.min(bytes.length, 8192);
        for (int index = 0; index < checked; index++) {
            if (bytes[index] == 0) return true;
        }
        return false;
    }
}
