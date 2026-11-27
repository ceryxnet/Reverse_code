package com.enterprise.legacy.pipeline.parsing;

import java.util.List;

public record JavaTypeFact(
        String name,
        String kind,
        int line,
        List<String> annotations,
        List<String> extendedTypes,
        List<String> implementedTypes) {
}
