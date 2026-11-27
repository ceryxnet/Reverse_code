package com.enterprise.discovery.docs;

import com.enterprise.discovery.parser.java.docs.DocumentationGenerator;
import com.enterprise.discovery.parser.java.docs.DocumentationSummary;

import java.nio.file.Path;

public final class DocumentationBundleGenerator {
    public DocumentationSummary generate(Path inputDirectory, Path outputDirectory)
            throws Exception {
        return new DocumentationGenerator().generate(inputDirectory,
                outputDirectory.resolve("documentation"));
    }
}
