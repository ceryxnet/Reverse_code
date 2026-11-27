package com.enterprise.discovery.parser.java.spring;

import java.util.List;

public record SpringBeanArtifact(
        String sourceFile,
        String beanName,
        String beanClass,
        String scope,
        List<String> refNames,
        boolean transactional,
        String sha256) {
}
