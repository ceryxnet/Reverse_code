package com.enterprise.discovery.parser.java.semantic;

import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Locale;

public record SemanticExtractionScope(
        String domain,
        String module,
        String packagePrefix,
        String triageReason,
        String sourceFile,
        String methodName,
        int line,
        int offset,
        int limit) {
    public SemanticExtractionScope {
        domain = normalizeWildcard(domain);
        module = normalizeWildcard(module);
        packagePrefix = normalizeWildcard(packagePrefix);
        triageReason = normalizeWildcard(triageReason);
        sourceFile = normalizeWildcard(sourceFile);
        methodName = normalizeWildcard(methodName);
        offset = Math.max(0, offset);
        limit = limit <= 0 || limit == Integer.MAX_VALUE
                ? Integer.MAX_VALUE : Math.min(limit, 5000);
    }

    public static SemanticExtractionScope all() {
        return new SemanticExtractionScope("", "", "", "", "", "", 0, 0, Integer.MAX_VALUE);
    }

    private static String normalizeWildcard(String value) {
        if (value == null) return "";
        String normalized = value.trim();
        return "*".equals(normalized) ? "" : normalized;
    }

    public boolean matches(SemanticCandidateArtifact candidate) {
        if (!domain.isBlank()
                && !domainFor(candidate.sourceFile()).equalsIgnoreCase(domain)) return false;
        if (!module.isBlank()
                && !moduleFor(candidate.sourceFile()).equalsIgnoreCase(module)) return false;
        if (!packagePrefix.isBlank()
                && !candidate.declaringType().startsWith(packagePrefix)) return false;
        if (!triageReason.isBlank()
                && !candidate.triageReason().equalsIgnoreCase(triageReason)) return false;
        if (!sourceFile.isBlank()
                && !candidate.sourceFile().equalsIgnoreCase(sourceFile)) return false;
        if (!methodName.isBlank()
                && !candidate.methodName().equalsIgnoreCase(methodName)) return false;
        return line <= 0 || candidate.line() == line;
    }

    public boolean isAll() {
        return domain.isBlank() && module.isBlank() && packagePrefix.isBlank()
                && triageReason.isBlank() && sourceFile.isBlank()
                && methodName.isBlank() && line <= 0 && offset == 0
                && limit == Integer.MAX_VALUE;
    }

    public String fileName() {
        if (isAll()) return "semantic-findings.jsonl";
        String identity = String.join("|",
                domain, module, packagePrefix, triageReason,
                sourceFile, methodName, Integer.toString(line), Integer.toString(offset),
                Integer.toString(limit));
        try {
            String hash = HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(
                            identity.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            return "semantic-findings-" + safeStem(domain.isBlank() ? module : domain)
                    + "-" + hash.substring(0, 12) + ".jsonl";
        } catch (Exception exception) {
            throw new IllegalStateException("Unable to create semantic scope key", exception);
        }
    }

    public static String domainFor(String sourceFile) {
        String[] segments = sourceFile.split("/");
        return segments.length == 0 ? "root" : segments[0];
    }

    public static String moduleFor(String sourceFile) {
        String[] segments = sourceFile.split("/");
        int count = Math.min(segments.length, 3);
        return String.join("/", java.util.Arrays.copyOf(segments, count));
    }

    private static String safeStem(String value) {
        String stem = value.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9]+", "-")
                .replaceAll("^-|-$", "");
        return stem.isBlank() ? "scope" : stem;
    }
}
