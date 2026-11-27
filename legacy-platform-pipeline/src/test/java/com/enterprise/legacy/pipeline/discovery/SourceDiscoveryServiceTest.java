package com.enterprise.legacy.pipeline.discovery;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void discoversSourceTypesLocAndArchives() throws Exception {
        Path source = tempDir.resolve("sources");
        Files.createDirectories(source.resolve("domain"));
        Files.writeString(source.resolve("domain/Order.java"),
                """
                public class Order {
                    public void calculate(boolean active) {
                        if (active) {
                            return;
                        }
                    }
                }
                """, StandardCharsets.UTF_8);
        Files.writeString(source.resolve("index.jsp"),
                "<html><body>Hello</body></html>\n", StandardCharsets.UTF_8);
        Files.writeString(source.resolve("struts-config.xml"),
                "<struts></struts>\n", StandardCharsets.UTF_8);
        Files.writeString(source.resolve("orders.sql"),
                "SELECT * FROM ORDERS;\n", StandardCharsets.UTF_8);
        Files.writeString(source.resolve("schema.ddl"),
                "CREATE TABLE ORDERS (ID INTEGER);\n", StandardCharsets.UTF_8);
        Files.write(source.resolve("frontend.ear"), new byte[] {1, 2, 3});

        Path output = tempDir.resolve("output");
        SourceDiscoveryResult result =
                new SourceDiscoveryService().discover(source, output);

        assertEquals(6, result.scannedFiles());
        assertEquals(6, result.changedFiles());
        assertEquals(11, result.javaLoc() + result.jspLoc() + result.xmlLoc()
                + result.sqlLoc() + result.ddlLoc());
        assertEquals(1, result.earCount());

        String jsonl = Files.readString(
                output.resolve(source.getFileName() + ".sources.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"JAVA\""));
        assertTrue(jsonl.contains("\"kind\":\"EAR\""));
        assertTrue(jsonl.contains("\"cyclomaticComplexity\":"));
    }

    @Test
    void unchangedRerunProducesNoChangedFiles() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source);
        Files.writeString(source.resolve("A.java"),
                "class A {}\n", StandardCharsets.UTF_8);

        Path output = tempDir.resolve("output");
        SourceDiscoveryService service = new SourceDiscoveryService();
        SourceDiscoveryResult first = service.discover(source, output);
        SourceDiscoveryResult second = service.discover(source, output);

        assertEquals(1, first.changedFiles());
        assertEquals(0, second.changedFiles());
        assertEquals(1, second.unchangedFiles());
        assertTrue(Files.exists(output.resolve(source.getFileName()
                + ".discovery-checkpoint.json")));
    }

    @Test
    void changedFileIsMarkedChangedAndExcludedDirectoriesAreSkipped() throws Exception {
        Path source = tempDir.resolve("source");
        Files.createDirectories(source.resolve("target"));
        Files.writeString(source.resolve("target/generated.java"),
                "class Generated {}\n", StandardCharsets.UTF_8);
        Path changedFile = source.resolve("A.java");
        Files.writeString(changedFile, "class A {}\n", StandardCharsets.UTF_8);

        SourceDiscoveryService service = new SourceDiscoveryService();
        Path output = tempDir.resolve("output");
        SourceDiscoveryResult first = service.discover(source, output);
        Files.writeString(changedFile, "class A { void run() {} }\n",
                StandardCharsets.UTF_8);
        SourceDiscoveryResult second = service.discover(source, output);

        assertEquals(1, first.scannedFiles());
        assertEquals(1, second.changedFiles());
        assertEquals(0, second.earCount());
    }

    @Test
    void classifiesSupportedExtensions() {
        assertEquals(SourceKind.JAVA, SourceDiscoveryService.classify(Path.of("A.java")));
        assertEquals(SourceKind.JSP, SourceDiscoveryService.classify(Path.of("A.jspx")));
        assertEquals(SourceKind.XML, SourceDiscoveryService.classify(Path.of("web.xml")));
        assertEquals(SourceKind.SQL, SourceDiscoveryService.classify(Path.of("A.db2")));
        assertEquals(SourceKind.DDL, SourceDiscoveryService.classify(Path.of("schema.ddl")));
        assertEquals(SourceKind.EAR, SourceDiscoveryService.classify(Path.of("app.ear")));
        assertEquals(SourceKind.WAR, SourceDiscoveryService.classify(Path.of("app.war")));
        assertEquals(SourceKind.JAR, SourceDiscoveryService.classify(Path.of("lib.jar")));
        assertEquals(SourceKind.OTHER, SourceDiscoveryService.classify(Path.of("README.txt")));
    }
}
