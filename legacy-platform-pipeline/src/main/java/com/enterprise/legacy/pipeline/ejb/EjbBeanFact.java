package com.enterprise.legacy.pipeline.ejb;

import java.util.List;

public record EjbBeanFact(
        String sourceFile,
        String ejbName,
        String ejbVersion,
        String beanKind,
        String implementation,
        String home,
        String remote,
        String localHome,
        String local,
        String ejbLink,
        List<String> interfaces,
        List<String> jndiNames) {
}
