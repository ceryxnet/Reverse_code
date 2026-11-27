package com.enterprise.legacy.pipeline;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class PipelineKindTest {
    @Test
    void containsAllFifteenPipelines() {
        assertEquals(15, PipelineKind.values().length);
    }
}
