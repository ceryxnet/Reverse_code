package com.enterprise.discovery.pipeline.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.enterprise.discovery.common.model.SourceType;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.Statement;

class SourceDiscoveryScannerTest {
    @TempDir
    Path tempDir;

    private JdbcDataSource dataSource;

    @BeforeEach
    void setUp() throws Exception {
        dataSource = new JdbcDataSource();
        dataSource.setURL("jdbc:h2:mem:" + tempDir.getFileName() + ";DB_CLOSE_DELAY=-1");
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE source_files (
                        id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                        repository_key VARCHAR(255),
                        relative_path VARCHAR(2048),
                        source_type VARCHAR(32),
                        module_type VARCHAR(32),
                        ear_name VARCHAR(255),
                        sha256 CHAR(64),
                        size_bytes BIGINT,
                        total_lines BIGINT,
                        code_lines BIGINT,
                        comment_lines BIGINT,
                        status VARCHAR(16),
                        discovered_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        updated_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
                        UNIQUE(repository_key, relative_path)
                    )
                    """);
        }
    }

    @Test
    void classifiesJavaXmlSqlAndArchives() {
        assertEquals(SourceType.JAVA, SourceDiscoveryScanner.classify(Path.of("Order.java")));
        assertEquals(SourceType.JSP, SourceDiscoveryScanner.classify(Path.of("order.jsp")));
        assertEquals(SourceType.XML_STRUTS, SourceDiscoveryScanner.classify(Path.of("struts-config.xml")));
        assertEquals(SourceType.XML_SPRING, SourceDiscoveryScanner.classify(Path.of("spring-context.xml")));
        assertEquals(SourceType.XML_EJB, SourceDiscoveryScanner.classify(Path.of("ejb-jar.xml")));
        assertEquals(SourceType.SQL_DB2, SourceDiscoveryScanner.classify(Path.of("order.sql")));
        assertEquals(SourceType.EAR, SourceDiscoveryScanner.classify(Path.of("frontend.ear")));
        assertEquals(SourceType.WAR, SourceDiscoveryScanner.classify(Path.of("web.war")));
        assertEquals(SourceType.JAR, SourceDiscoveryScanner.classify(Path.of("domain.jar")));
        assertEquals(SourceType.PROPERTIES, SourceDiscoveryScanner.classify(Path.of("application.properties")));
        assertEquals(SourceType.REPORT_TEMPLATE,
                SourceDiscoveryScanner.classify(Path.of("invoice.jrxml")));
        assertEquals(SourceType.REPORT_COMPILED,
                SourceDiscoveryScanner.classify(Path.of("invoice.jasper")));
        assertEquals(SourceType.WEB_ASSET,
                SourceDiscoveryScanner.classify(Path.of("app.js")));
        assertEquals(SourceType.IMAGE,
                SourceDiscoveryScanner.classify(Path.of("logo.png")));
        assertEquals(SourceType.DOCUMENT,
                SourceDiscoveryScanner.classify(Path.of("spec.docx")));
        assertEquals(SourceType.FONT,
                SourceDiscoveryScanner.classify(Path.of("font.ttf")));
    }

    @Test
    void keepsInventoriesSeparateByRepository() throws Exception {
        Path first = tempDir.resolve("FIRST");
        Path second = tempDir.resolve("SECOND");
        Files.createDirectories(first);
        Files.createDirectories(second);
        Files.writeString(first.resolve("same.java"), "class First {}");
        Files.writeString(second.resolve("same.java"), "class Second {}");
        SourceDiscoveryScanner scanner =
                new SourceDiscoveryScanner(dataSource, new ObjectMapper());

        scanner.scan(first, tempDir.resolve("first.json"));
        scanner.scan(second, tempDir.resolve("second.json"));

        try (Connection connection = dataSource.getConnection();
             var statement = connection.prepareStatement(
                     "SELECT COUNT(*) FROM source_files WHERE repository_key = ?")) {
            statement.setString(1, "FIRST");
            try (var result = statement.executeQuery()) {
                assertTrue(result.next());
                assertEquals(1, result.getLong(1));
            }
            statement.setString(1, "SECOND");
            try (var result = statement.executeQuery()) {
                assertTrue(result.next());
                assertEquals(1, result.getLong(1));
            }
        }
    }

    @Test
    void firstScanMarksNewAndSecondScanMarksUnchanged() throws Exception {
        Path root = tempDir.resolve("repository");
        Files.createDirectories(root.resolve("ear1"));
        Files.writeString(root.resolve("ear1/Order.java"),
                """
                // comment
                package com.example;
                class Order {
                    void calculate() {
                        int value = 1;
                    }
                }
                """, StandardCharsets.UTF_8);

        SourceDiscoveryScanner scanner =
                new SourceDiscoveryScanner(dataSource, new ObjectMapper());
        SourceDiscoverySummary first = scanner.scan(root,
                tempDir.resolve("repository_inventory_summary.json"));
        SourceDiscoverySummary second = scanner.scan(root,
                tempDir.resolve("repository_inventory_summary.json"));

        assertEquals(1, first.newFiles());
        assertEquals(0, second.modifiedFiles());
        assertEquals(1, second.unchangedFiles());
        assertTrue(Files.exists(tempDir.resolve("repository_inventory_summary.json")));
    }

    @Test
    void modifiedAndDeletedFilesAreDetected() throws Exception {
        Path root = tempDir.resolve("repository");
        Files.createDirectories(root);
        Path javaFile = root.resolve("A.java");
        Files.writeString(javaFile, "class A {}", StandardCharsets.UTF_8);
        SourceDiscoveryScanner scanner =
                new SourceDiscoveryScanner(dataSource, new ObjectMapper());
        scanner.scan(root, tempDir.resolve("summary.json"));
        Files.writeString(javaFile, "class A { void run() {} }", StandardCharsets.UTF_8);
        SourceDiscoverySummary modified = scanner.scan(root,
                tempDir.resolve("summary.json"));
        assertEquals(1, modified.modifiedFiles());
        Files.delete(javaFile);
        SourceDiscoverySummary deleted = scanner.scan(root,
                tempDir.resolve("summary.json"));
        assertEquals(1, deleted.deletedFiles());
    }

    @Test
    void toleratesLegacyNonUtf8SourceEncoding() throws Exception {
        Path root = tempDir.resolve("repository");
        Files.createDirectories(root);
        Files.write(root.resolve("Legacy.java"),
                new byte[] {
                        '/', '/', ' ', 'c', 'a', 'f', (byte) 0xE8, '\n',
                        'c', 'l', 'a', 's', 's', ' ', 'L', 'e', 'g', 'a', 'c', 'y', ' ', '{', '}', '\n'
                });

        SourceDiscoverySummary summary = new SourceDiscoveryScanner(
                dataSource, new ObjectMapper())
                .scan(root, tempDir.resolve("summary.json"));

        assertEquals(1, summary.totalFiles());
        assertEquals(2, summary.totalLines());
        assertEquals(1, summary.codeLines());
        assertEquals(1, summary.commentLines());
    }

    @Test
    void inventoriesFilesWithUnknownExtensions() throws Exception {
        Path root = tempDir.resolve("all-files");
        Files.createDirectories(root);
        Files.writeString(root.resolve("report.jrxml"), "<jasperReport/>",
                StandardCharsets.UTF_8);
        Files.write(root.resolve("diagram.png"), new byte[] {1, 2, 3});
        Files.writeString(root.resolve("notes.txt"), "legacy notes",
                StandardCharsets.UTF_8);

        SourceDiscoverySummary summary = new SourceDiscoveryScanner(
                dataSource, new ObjectMapper())
                .scan(root, tempDir.resolve("all-files-summary.json"));

        assertEquals(3, summary.totalFiles());
    }
}
