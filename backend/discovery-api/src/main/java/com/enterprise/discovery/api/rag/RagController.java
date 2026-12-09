package com.enterprise.discovery.api.rag;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;

@RestController
@RequestMapping("/api/rag")
public class RagController {
    private final RagService ragService;

    public RagController(RagService ragService) {
        this.ragService = ragService;
    }

    @PostMapping(value = "/query", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public RagResponse query(@RequestBody RagQuery request) throws IOException {
        return ragService.query(
                request.query(), request.repository(), request.limit(), request.offset());
    }

    @GetMapping(value = "/query", produces = MediaType.APPLICATION_JSON_VALUE)
    public RagResponse queryGet(@RequestParam("q") String query,
                                @RequestParam(defaultValue = "") String repository,
                                @RequestParam(defaultValue = "5") int limit,
                                @RequestParam(defaultValue = "0") int offset)
            throws IOException {
        return ragService.query(query, repository, limit, offset);
    }

    @PostMapping(value = "/chat", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public RagResponse chat(@RequestBody RagQuery request) throws IOException {
        RagResponse evidence = ragService.query(
                request.query(), request.repository(), request.limit(), request.offset());
        String answer = evidence.answer()
                + (evidence.citations().isEmpty()
                ? "" : "\nSources: " + evidence.citations().stream()
                .map(citation -> "["
                        + (citation.sourceFile() == null ? "" : "File: " + citation.sourceFile())
                        + (citation.line() == null ? "" : ", Riga: " + citation.line())
                        + (citation.db2Object() == null ? "" : ", Tabella DB2: " + citation.db2Object())
                        + (citation.businessRuleId() == null ? "" : ", Regola: " + citation.businessRuleId())
                        + "]")
                .distinct().toList());
        return new RagResponse(answer, evidence.citations(),
                evidence.matchedFacts(), evidence.score(),
                evidence.total(), evidence.offset(), evidence.limit());
    }

    @PostMapping(value = "/chat/stream", consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter chatStream(@RequestBody RagQuery request) throws IOException {
        SseEmitter emitter = new SseEmitter(300_000L);
        RagResponse evidence = ragService.query(
                request.query(), request.repository(), request.limit(), request.offset());
        try {
            emitter.send(SseEmitter.event().name("answer").data(evidence.answer()));
            emitter.send(SseEmitter.event().name("citations")
                    .data(evidence.citations()));
            emitter.complete();
        } catch (IOException exception) {
            emitter.completeWithError(exception);
        }
        return emitter;
    }
}
