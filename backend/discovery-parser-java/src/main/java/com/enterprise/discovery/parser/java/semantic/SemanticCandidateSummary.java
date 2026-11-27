package com.enterprise.discovery.parser.java.semantic;

public record SemanticCandidateSummary(
        String domain,
        String module,
        String sourceFile,
        String declaringType,
        String methodName,
        int line,
        long cyclomaticComplexity,
        String triageReason) {
    public static SemanticCandidateSummary from(SemanticCandidateArtifact candidate) {
        return new SemanticCandidateSummary(
                SemanticExtractionScope.domainFor(candidate.sourceFile()),
                SemanticExtractionScope.moduleFor(candidate.sourceFile()),
                candidate.sourceFile(),
                candidate.declaringType(),
                candidate.methodName(),
                candidate.line(),
                candidate.cyclomaticComplexity(),
                candidate.triageReason());
    }
}
