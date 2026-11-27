package com.enterprise.legacy.pipeline.ejb;

import java.nio.file.Path;

public final class EjbJndiDiscoveryCli {
    private EjbJndiDiscoveryCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: EjbJndiDiscoveryCli <source-root> <output-directory>");
        }
        EjbDiscoverySummary result =
                new EjbJndiDiscoveryService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "descriptors=" + result.descriptorFiles()
                        + " bindings=" + result.bindingFiles()
                        + " java=" + result.javaFiles()
                        + " beans=" + result.beans()
                        + " jndiBindings=" + result.bindings()
                        + " lookups=" + result.lookups()
                        + " resolved=" + result.resolvedLookups()
                        + " unresolved=" + result.unresolvedLookups()
                        + " unchanged=" + result.unchangedFiles()
                        + " failures=" + result.parseFailures());
    }
}
