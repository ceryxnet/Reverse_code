package com.enterprise.discovery.parser.java.flow;

import java.util.List;

public record EndToEndFlowArtifact(
        String flowId,
        String screen,
        String strutsAction,
        String actionType,
        String presentationType,
        String servletName,
        String ejbBean,
        String springBean,
        String daoMethod,
        String jdbcType,
        String operation,
        String physicalObject,
        String transactionInfo,
        List<String> sourceRefs,
        List<String> unresolvedSteps,
        String sha256) {
}
