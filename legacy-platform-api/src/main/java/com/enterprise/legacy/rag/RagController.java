package com.enterprise.legacy.rag;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.file.Path;

@RestController
@RequestMapping("/api/rag")
public class RagController {
    private final RagService ragService;
    private final Path inputDirectory;

    public RagController(RagService ragService,
                         @Value("${rag.input-directory:./rag-input}") String inputDirectory) {
        this.ragService = ragService;
        this.inputDirectory = Path.of(inputDirectory);
    }

    @PostMapping(value = "/query",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public RagResult query(@RequestBody RagQueryRequest request) throws IOException {
        return ragService.query(inputDirectory, request.query(),
                request.limit());
    }

    @GetMapping(value = "/query", produces = MediaType.APPLICATION_JSON_VALUE)
    public RagResult queryGet(@RequestParam String q,
                              @RequestParam(defaultValue = "5") int limit)
            throws IOException {
        return ragService.query(inputDirectory, q, limit);
    }
}
