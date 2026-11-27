package com.enterprise.legacy.pipeline.parsing;

import java.nio.file.Path;

public final class JavaSourceParsingCli {
    private JavaSourceParsingCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: JavaSourceParsingCli <source-root> <output-directory>");
        }
        JavaParsingSummary result =
                new JavaSourceParsingService().parse(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "parsed=" + result.parsedFiles()
                        + " failed=" + result.failedFiles()
                        + " unchanged=" + result.unchangedFiles()
                        + " types=" + result.typeFacts()
                        + " methods=" + result.methodFacts()
                        + " reflections=" + result.reflectionFacts());
    }
}
