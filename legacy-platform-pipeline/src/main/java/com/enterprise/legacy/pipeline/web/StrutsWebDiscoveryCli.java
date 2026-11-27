package com.enterprise.legacy.pipeline.web;

import java.nio.file.Path;

public final class StrutsWebDiscoveryCli {
    private StrutsWebDiscoveryCli() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            throw new IllegalArgumentException(
                    "Usage: StrutsWebDiscoveryCli <source-root> <output-directory>");
        }
        WebDiscoverySummary result =
                new StrutsWebDiscoveryService().discover(Path.of(args[0]), Path.of(args[1]));
        System.out.println(
                "xml=" + result.xmlFiles()
                        + " jsp=" + result.jspFiles()
                        + " actions=" + result.actions()
                        + " forms=" + result.formBeans()
                        + " tiles=" + result.tiles()
                        + " validations=" + result.validations()
                        + " unresolved=" + result.unresolvedForwards()
                        + " unchanged=" + result.unchangedFiles()
                        + " failures=" + result.parseFailures());
    }
}
