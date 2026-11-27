package com.enterprise.legacy.pipeline.flow;

import java.util.List;

public record EndToEndFlowFact(
        String flowId,
        String screen,
        String strutsAction,
        String actionType,
        String ejbBean,
        String springBean,
        String daoMethod,
        String jdbcType,
        String operation,
        String physicalObject,
        String transaction,
        List<String> sourceRefs,
        List<String> unresolvedSteps) {
}
