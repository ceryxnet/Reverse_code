package com.enterprise.discovery.api.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class SemanticResultsControllerTest {
    @TempDir
    Path root;

    MockMvc mvc;

    @BeforeEach
    void setup() throws Exception {
        write("alpha_DISCOVER/semantic", """
                {"sourceFile":"Payments/Core/Service/Order.java","declaringType":"example.Order","methodName":"submit","status":"SUCCEEDED","timestamp":"2026-01-01","response":"ok"}
                {"sourceFile":"Loans/Core/Service/Loan.java","declaringType":"example.Loan","methodName":"approve","status":"SUCCEEDED","timestamp":"2026-01-02","response":"ok"}
                invalid
                """);
        write("beta_DISCOVER/semantic", """
                {"sourceFile":"Other/Core/Service/Other.java","methodName":"other","status":"SUCCEEDED","timestamp":"2026-01-03","response":"ok"}
                """);
        write("semantic", """
                {"sourceFile":"Legacy/Old.java","methodName":"legacy","status":"SUCCEEDED","timestamp":"2026-01-04","response":"ok"}
                """);
        mvc = MockMvcBuilders.standaloneSetup(
                new SemanticResultsController(root.toString(), new ObjectMapper())).build();
    }

    @Test
    void readsOnlySelectedRepositoryAndPreservesFacetsWhenFiltered() throws Exception {
        mvc.perform(get("/api/semantic-results")
                        .param("repository", "alpha").param("domain", "Payments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].methodName").value("submit"))
                .andExpect(jsonPath("$.domains.length()").value(2))
                .andExpect(jsonPath("$.modules.length()").value(2))
                .andExpect(jsonPath("$.malformedLines").value(1));
        mvc.perform(get("/api/semantic-results").param("repository", "beta"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].methodName").value("other"));
    }

    @Test
    void supportsLegacyPathAndEmptyRepositoryOutput() throws Exception {
        mvc.perform(get("/api/semantic-results"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].methodName").value("legacy"));
        mvc.perform(get("/api/semantic-results").param("repository", "empty"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void rejectsPathsAndOutputDirectorySymlinksEscapingRoot() throws Exception {
        mvc.perform(get("/api/semantic-results").param("repository", "../beta"))
                .andExpect(status().isBadRequest());
        Path outside = Files.createTempDirectory(root.getParent(), "semantic-outside-");
        try {
            Files.createSymbolicLink(root.resolve("escape_DISCOVER"), outside);
            Files.createDirectory(outside.resolve("semantic"));
            mvc.perform(get("/api/semantic-results").param("repository", "escape"))
                    .andExpect(status().isForbidden());
        } finally {
            Files.delete(outside.resolve("semantic"));
            Files.delete(outside);
        }
    }

    private void write(String directory, String content) throws Exception {
        Path location = Files.createDirectories(root.resolve(directory));
        Files.writeString(location.resolve("semantic-findings-test.jsonl"), content);
    }
}
