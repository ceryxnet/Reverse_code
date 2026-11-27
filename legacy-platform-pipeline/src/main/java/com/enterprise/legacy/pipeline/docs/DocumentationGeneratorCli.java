package com.enterprise.legacy.pipeline.docs;

import java.nio.file.Path;

public final class DocumentationGeneratorCli {
    private DocumentationGeneratorCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: DocumentationGeneratorCli <pipeline-output-directory> <documentation-directory>");
        }
        DocumentationSummary result =
                new DocumentationGeneratorService().generate(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "facts=" + result.inputFacts()
                        + " markdown=" + result.markdownFiles()
                        + " asciidoc=" + result.asciiDocFiles()
                        + " html=" + result.htmlFiles()
                        + " mermaid=" + result.mermaidFiles()
                        + " plantuml=" + result.plantUmlFiles()
                        + " drawio=" + result.drawIoFiles()
                        + " openapi=" + result.openApiFiles()
                        + " broken=" + result.brokenLinks()
                        + " missingCitations=" + result.missingCitations()
                        + " unchanged=" + result.unchangedRuns()
                        + " failures=" + result.parseFailures());
    }
}
