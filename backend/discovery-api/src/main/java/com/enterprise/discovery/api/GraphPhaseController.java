package com.enterprise.discovery.api;

import com.enterprise.discovery.graph.CypherAnalyticsCatalog;
import com.enterprise.discovery.graph.GraphLoadSummary;
import com.enterprise.discovery.graph.GraphQueryService;
import com.enterprise.discovery.graph.Neo4jGraphLoader;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.file.Path;
import java.util.Map;

@RestController
@RequestMapping("/phase4/graph")
public class GraphPhaseController {
    private final GraphQueryService graphQueryService;

    public GraphPhaseController(GraphQueryService graphQueryService) {
        this.graphQueryService = graphQueryService;
    }
    @Value("${NEO4J_URI:bolt://localhost:7687}")
    private String neo4jUri;

    @Value("${NEO4J_USERNAME:neo4j}")
    private String neo4jUsername;

    @Value("${NEO4J_PASSWORD:change-me}")
    private String neo4jPassword;

    @GetMapping("/analytics")
    public Map<String, String> analytics() {
        return CypherAnalyticsCatalog.queries();
    }

    @GetMapping("/summary")
    public Map<String, Object> summary(@RequestParam String repository) {
        return graphQueryService.summary(repository);
    }

    @GetMapping("/explore")
    public Map<String, Object> explore(
            @RequestParam(defaultValue = "") String q,
            @RequestParam String repository,
            @RequestParam(defaultValue = "") String label,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "30") int limit) {
        return graphQueryService.explore(repository, q, label, offset, limit);
    }

    @GetMapping("/neighborhood")
    public Map<String, Object> neighborhood(
            @RequestParam String key,
            @RequestParam String repository,
            @RequestParam(defaultValue = "60") int limit) {
        return graphQueryService.neighborhood(repository, key, limit);
    }

    @GetMapping("/path")
    public Map<String, Object> path(
            @RequestParam String from,
            @RequestParam String to,
            @RequestParam String repository,
            @RequestParam(defaultValue = "8") int maxDepth) {
        return graphQueryService.shortestPath(repository, from, to, maxDepth);
    }

    @PostMapping("/load")
    public GraphLoadSummary load(
            @RequestParam String graphDirectory) throws Exception {
        return new Neo4jGraphLoader().load(
                Path.of(graphDirectory), neo4jUri, neo4jUsername, neo4jPassword);
    }
}
