package com.enterprise.discovery.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:pipeline;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.flyway.enabled=false"
})
@AutoConfigureMockMvc
class PipelineIntegrationTest {
    @TempDir
    Path tempDir;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    DataSource dataSource;

    @BeforeEach
    void createSourceFilesTable() throws Exception {
        try (var connection = dataSource.getConnection();
             var statement = connection.createStatement()) {
            statement.execute("""
                    CREATE TABLE IF NOT EXISTS source_files (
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
    void sourceDiscoveryRestEndpointReturnsIncrementalSummary() throws Exception {
        Path repository = tempDir.resolve("repository");
        Files.createDirectories(repository.resolve("ear1"));
        Files.writeString(repository.resolve("ear1/Order.java"),
                """
                package com.example;
                // Order source
                public class Order {
                    public void execute() {}
                }
                """, StandardCharsets.UTF_8);

        mockMvc.perform(post("/api/pipelines/source-discovery")
                        .param("repository", repository.toString())
                        .param("report", tempDir.resolve("summary.json").toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newFiles").value(1))
                .andExpect(jsonPath("$.modifiedFiles").value(0))
                .andExpect(jsonPath("$.totalLines").value(5));

        mockMvc.perform(post("/api/pipelines/source-discovery")
                        .param("repository", repository.toString())
                        .param("report", tempDir.resolve("summary.json").toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unchangedFiles").value(1))
                .andExpect(jsonPath("$.modifiedFiles").value(0));
    }

}
