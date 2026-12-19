package com.enterprise.discovery.api;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.enterprise.discovery.common.model.SourceType;
import com.enterprise.discovery.pipeline.core.SourceDiscoveryScanner;
import com.enterprise.discovery.pipeline.core.SourceDiscoverySummary;
import com.enterprise.discovery.parser.java.web.StrutsXmlAndJspParser;
import com.enterprise.discovery.parser.java.web.WebDiscoverySummary;
import com.enterprise.discovery.parser.java.ejb.EjbJndiParser;
import com.enterprise.discovery.parser.java.ejb.EjbDiscoverySummary;
import com.enterprise.discovery.parser.java.spring.SpringXmlAndAnnotationParser;
import com.enterprise.discovery.parser.java.spring.SpringDiscoverySummary;
import com.enterprise.discovery.parser.java.db2.Db2SqlPlParser;
import com.enterprise.discovery.parser.java.db2.Db2DiscoverySummary;
import com.enterprise.discovery.parser.java.db2.Db2CatalogReader;
import com.enterprise.discovery.parser.java.lineage.Db2LineageParser;
import com.enterprise.discovery.parser.java.lineage.Db2LineageSummary;
import com.enterprise.discovery.parser.java.callgraph.CallGraphParser;
import com.enterprise.discovery.parser.java.callgraph.CallGraphSummary;
import com.enterprise.discovery.parser.java.flow.EndToEndFlowCorrelator;
import com.enterprise.discovery.parser.java.flow.EndToEndFlowSummary;
import com.enterprise.discovery.parser.java.flow.ObjectFunctionFlowExtractor;
import com.enterprise.discovery.parser.java.flow.ObjectFunctionFlowSummary;
import com.enterprise.discovery.parser.java.knowledge.Neo4jBatchBuilder;
import com.enterprise.discovery.parser.java.knowledge.Neo4jBatchSummary;
import com.enterprise.discovery.parser.java.semantic.SemanticTriageAndCache;
import com.enterprise.discovery.parser.java.semantic.AiNodeProvider;
import com.enterprise.discovery.parser.java.semantic.SemanticExtractionConfig;
import com.enterprise.discovery.parser.java.semantic.SemanticExtractionSummary;
import com.enterprise.discovery.parser.java.semantic.SemanticExtractionScope;
import com.enterprise.discovery.parser.java.semantic.SemanticCandidateSummary;
import com.enterprise.discovery.parser.java.semantic.SemanticDomainSummary;
import com.enterprise.discovery.parser.java.business.BusinessDiscoveryAggregator;
import com.enterprise.discovery.parser.java.business.BusinessDiscoverySummary;
import com.enterprise.discovery.parser.java.agnostic.AgnosticModelBuilder;
import com.enterprise.discovery.parser.java.agnostic.AgnosticModelSummary;
import com.enterprise.discovery.parser.java.modernization.ModernizationDddBuilder;
import com.enterprise.discovery.parser.java.modernization.ModernizationSummary;
import com.enterprise.discovery.parser.java.docs.DocumentationGenerator;
import com.enterprise.discovery.parser.java.docs.DocumentationSummary;
import com.enterprise.discovery.framework.struts.StrutsDiscoveryService;
import com.enterprise.discovery.framework.struts.StrutsDiscoverySummary;
import com.enterprise.discovery.framework.ejb.EjbCrossEarDiscoveryService;
import com.enterprise.discovery.framework.spring.SpringFrameworkDiscoveryService;
import com.enterprise.discovery.db2.offline.Db2DdlDiscoveryService;
import com.enterprise.discovery.db2.lineage.Db2DynamicLineageService;
import com.enterprise.discovery.db2.lineage.LineageSummary;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.nio.file.Path;
import java.nio.file.Files;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

@RestController
@RequestMapping("/api/pipelines")
public class PipelineController {
    private final DataSource dataSource;
    private final ObjectMapper objectMapper;
    private final JdbcTemplate jdbcTemplate;
    private final SemanticExtractionJobService semanticJobs;
    private final Path repositoryMount;
    private final Path outputMount;

    public PipelineController(DataSource dataSource, ObjectMapper objectMapper,
                              JdbcTemplate jdbcTemplate,
                              SemanticExtractionJobService semanticJobs,
                              @org.springframework.beans.factory.annotation.Value(
                                      "${discovery.source.repository:/input/legacy-app}")
                              String repositoryMount,
                              @org.springframework.beans.factory.annotation.Value(
                                      "${discovery.rag.input-directory:/app/rag-output}")
                              String outputMount) {
        this.dataSource = dataSource;
        this.objectMapper = objectMapper;
        this.jdbcTemplate = jdbcTemplate;
        this.semanticJobs = semanticJobs;
        this.repositoryMount = Path.of(repositoryMount).toAbsolutePath().normalize();
        this.outputMount = Path.of(outputMount).toAbsolutePath().normalize();
    }

    @GetMapping("/repositories")
    public Map<String, Object> repositories() throws IOException {
        if (!Files.isDirectory(repositoryMount)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Volume sorgenti non disponibile: " + repositoryMount);
        }
        Files.createDirectories(outputMount);
        List<Map<String, Object>> repositories;
        try (Stream<Path> paths = Files.list(repositoryMount)) {
            repositories = paths
                    .filter(Files::isDirectory)
                    .filter(path -> !path.getFileName().toString().startsWith("."))
                    .sorted(Comparator.comparing(path ->
                            path.getFileName().toString().toLowerCase()))
                    .map(path -> {
                        String name = path.getFileName().toString();
                        Map<String, Object> repository = new LinkedHashMap<>();
                        repository.put("name", name);
                        repository.put("sourcePath", path.toAbsolutePath()
                                .normalize().toString());
                        repository.put("outputDirectory", outputMount
                                .resolve(name + "_DISCOVER").toString());
                        return repository;
                    })
                    .toList();
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sourceRoot", repositoryMount.toString());
        result.put("outputRoot", outputMount.toString());
        result.put("repositories", repositories);
        return result;
    }

    @PostMapping("/source-discovery")
    public SourceDiscoverySummary sourceDiscovery(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./repository_inventory_summary.json") String report)
            throws Exception {
        return new SourceDiscoveryScanner(dataSource, objectMapper)
                .scan(Path.of(repository), Path.of(report));
    }

    @PostMapping("/struts-web-discovery")
    public WebDiscoverySummary strutsWebDiscovery(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./struts-web-output.jsonl") String output)
            throws Exception {
        Path root = Path.of(repository);
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".xml") || name.endsWith(".jsp")
                                || name.endsWith(".jspx") || name.endsWith(".java");
                    })
                    .limit(500000)
                    .toList();
        }
        return new StrutsXmlAndJspParser(objectMapper)
                .parseBatch(sources, root, Path.of(output));
    }

    @PostMapping("/ejb-jndi-discovery")
    public EjbDiscoverySummary ejbJndiDiscovery(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./ejb-jndi-output.jsonl") String output)
            throws Exception {
        Path root = Path.of(repository);
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".java") || name.endsWith(".xml")
                                || name.endsWith(".xmi");
                    })
                    .limit(500000)
                    .toList();
        }
        return new EjbJndiParser().parseBatch(sources, root, Path.of(output));
    }

    @PostMapping("/spring-discovery")
    public SpringDiscoverySummary springDiscovery(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./spring-output.jsonl") String output)
            throws Exception {
        Path root = Path.of(repository);
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".java") || name.endsWith(".xml");
                    })
                    .limit(500000)
                    .toList();
        }
        return new SpringXmlAndAnnotationParser()
                .parseBatch(sources, root, Path.of(output));
    }

    @PostMapping("/db2-discovery")
    public Db2DiscoverySummary db2Discovery(
            @RequestParam String db2LookOrDdlDirectory,
            @RequestParam(defaultValue = "./db2-output.jsonl") String output)
            throws Exception {
        Path root = Path.of(db2LookOrDdlDirectory);
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".ddl") || name.endsWith(".sql")
                                || name.endsWith(".db2") || name.endsWith(".sqlpl");
                    })
                    .limit(500000)
                    .toList();
        }
        return new Db2SqlPlParser().parseBatch(sources, root, Path.of(output));
    }

    @PostMapping("/db2-lineage")
    public Db2LineageSummary db2Lineage(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./db2-lineage-output.jsonl") String output)
            throws Exception {
        Path root = Path.of(repository);
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".java") || name.endsWith(".sql")
                                || name.endsWith(".db2") || name.endsWith(".sqlpl");
                    })
                    .limit(500000)
                    .toList();
        }
        return new Db2LineageParser().parseBatch(sources, root, Path.of(output));
    }

    @PostMapping("/call-graph")
    public CallGraphSummary callGraph(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./callgraph-output.jsonl") String output)
            throws Exception {
        Path root = Path.of(repository);
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".java") || name.endsWith(".class")
                                || name.endsWith(".jar") || name.endsWith(".war")
                                || name.endsWith(".ear");
                    })
                    .limit(500000)
                    .toList();
        }
        return new CallGraphParser().parseBatch(sources, root, Path.of(output));
    }

    @PostMapping("/enterprise-e2e-flow")
    public EndToEndFlowSummary enterpriseE2eFlow(
            @RequestParam String pipelineOutputDirectory,
            @RequestParam(defaultValue = "./enterprise-e2e-output.jsonl") String output)
            throws Exception {
        return new EndToEndFlowCorrelator().correlate(
                Path.of(pipelineOutputDirectory), Path.of(output));
    }

    @PostMapping("/object-function-flows")
    public ObjectFunctionFlowSummary objectFunctionFlows(
            @RequestParam String repository,
            @RequestParam String webOutput,
            @RequestParam(defaultValue = "object-function-flow-output.jsonl")
            String output) throws IOException {
        return new ObjectFunctionFlowExtractor().extract(
                Path.of(repository), Path.of(webOutput), Path.of(output));
    }

    @PostMapping("/knowledge-graph")
    public Neo4jBatchSummary knowledgeGraph(
            @RequestParam String pipelineOutputDirectory,
            @RequestParam(defaultValue = "./neo4j-batch") String outputDirectory)
            throws Exception {
        return new Neo4jBatchBuilder().build(
                Path.of(pipelineOutputDirectory), Path.of(outputDirectory));
    }

    @PostMapping("/semantic-extraction")
    public SemanticExtractionSummary semanticExtraction(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./semantic-output") String outputDirectory,
            @RequestParam(defaultValue = "http://127.0.0.1:11434") String aiNodeUrl,
            @RequestParam(defaultValue = "ollama") String provider,
            @RequestParam String modelName,
            @RequestParam(defaultValue = "") String domain,
            @RequestParam(defaultValue = "") String module,
            @RequestParam(defaultValue = "") String packagePrefix,
            @RequestParam(defaultValue = "") String triageReason,
            @RequestParam(defaultValue = "") String sourceFile,
            @RequestParam(defaultValue = "") String methodName,
            @RequestParam(defaultValue = "0") int line,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "0") int limit)
            throws Exception {
        String configuredUrl = normalizeAiNodeUrl(aiNodeUrl);
        try {
            return new SemanticTriageAndCache(
                    SemanticExtractionConfig.defaults(configuredUrl, provider, modelName))
                    .extract(Path.of(repository), Path.of(outputDirectory),
                            new SemanticExtractionScope(
                                    domain, module, packagePrefix, triageReason,
                                    sourceFile, methodName, line, offset, limit));
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid semantic extraction request: " + exception.getMessage(),
                    exception);
        } catch (java.io.IOException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY,
                    "Semantic AI extraction failed: "
                            + (exception.getMessage() == null
                            ? exception.getClass().getSimpleName()
                            : exception.getMessage()),
                    exception);
        }
    }

    @PostMapping("/semantic-extraction/jobs")
    public Map<String, Object> startSemanticJob(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./semantic-output") String outputDirectory,
            @RequestParam(defaultValue = "http://127.0.0.1:11434") String aiNodeUrl,
            @RequestParam(defaultValue = "ollama") String provider,
            @RequestParam String modelName,
            @RequestHeader(name = "X-AI-API-Key", defaultValue = "") String apiKey,
            @RequestParam(defaultValue = "") String domain,
            @RequestParam(defaultValue = "") String module,
            @RequestParam(defaultValue = "") String packagePrefix,
            @RequestParam(defaultValue = "") String triageReason,
            @RequestParam(defaultValue = "") String sourceFile,
            @RequestParam(defaultValue = "") String methodName,
            @RequestParam(defaultValue = "0") int line,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "0") int limit) {
        return semanticJobs.start(
                Path.of(repository), Path.of(outputDirectory),
                normalizeAiNodeUrl(aiNodeUrl),
                provider,
                modelName,
                apiKey,
                new SemanticExtractionScope(domain, module, packagePrefix,
                        triageReason, sourceFile, methodName, line, offset, limit));
    }

    @GetMapping("/semantic-models")
    public List<String> semanticModels(
            @RequestParam String aiNodeUrl,
            @RequestParam(defaultValue = "ollama") String provider,
            @RequestHeader(name = "X-AI-API-Key", defaultValue = "") String apiKey)
            throws IOException, InterruptedException {
        String configuredUrl = normalizeAiNodeUrl(aiNodeUrl);
        AiNodeProvider aiProvider;
        try {
            aiProvider = AiNodeProvider.from(provider);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
        URI endpoint;
        try {
            endpoint = URI.create(aiProvider.modelsEndpoint(configuredUrl));
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
                            "URL Nodo AI non valido: " + aiNodeUrl, exception);
        }
        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder(endpoint)
                        .timeout(Duration.ofSeconds(10))
                        .GET();
        if (!apiKey.isBlank()) {
            requestBuilder.header("Authorization", "Bearer " + apiKey.trim());
        }
        HttpRequest request = requestBuilder.build();
        HttpClient client = HttpClient.newBuilder()
                        .connectTimeout(Duration.ofSeconds(10))
                        .build();
        HttpResponse<String> response;
        try {
            response = client.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (IOException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                            "Impossibile interrogare il Nodo AI: " + configuredUrl
                                    + ". Verificare che il server sia avviato e in ascolto "
                                    + "su 0.0.0.0 o che 'Serve on Local Network' sia abilitato.",
                            exception);
        }
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                            "Il Nodo AI ha restituito HTTP " + response.statusCode()
                                    + " da " + endpoint);
        }
        return aiProvider.extractModelNames(objectMapper.readTree(response.body()));
    }

    @GetMapping("/semantic-extraction/jobs/current")
    public Map<String, Object> currentSemanticJob() {
        return semanticJobs.current();
    }

    @GetMapping("/semantic-extraction/jobs/{id}")
    public Map<String, Object> semanticJob(
            @org.springframework.web.bind.annotation.PathVariable String id) {
        return semanticJobs.get(id);
    }

    @org.springframework.web.bind.annotation.DeleteMapping(
            "/semantic-extraction/jobs/{id}")
    public Map<String, Object> cancelSemanticJob(
            @org.springframework.web.bind.annotation.PathVariable String id) {
        return semanticJobs.cancel(id);
    }

    @GetMapping("/semantic-domains")
    public List<SemanticDomainSummary> semanticDomains(
            @RequestParam String repository) throws IOException {
        return new SemanticTriageAndCache(
                SemanticExtractionConfig.defaults("http://127.0.0.1"))
                .domains(Path.of(repository));
    }

    @GetMapping("/semantic-sources")
    public List<com.enterprise.discovery.parser.java.semantic.SemanticJavaSourceSummary>
            semanticSources(
                    @RequestParam String repository,
                    @RequestParam(defaultValue = "") String domain,
                    @RequestParam(defaultValue = "") String module) throws IOException {
        return new SemanticTriageAndCache(
                SemanticExtractionConfig.defaults("http://127.0.0.1"))
                .javaSources(Path.of(repository), domain, module);
    }

    @GetMapping("/semantic-candidates")
    public List<SemanticCandidateSummary> semanticCandidates(
            @RequestParam String repository,
            @RequestParam(defaultValue = "") String domain,
            @RequestParam(defaultValue = "") String module,
            @RequestParam(defaultValue = "") String packagePrefix,
            @RequestParam(defaultValue = "") String triageReason,
            @RequestParam(defaultValue = "") String sourceFile,
            @RequestParam(defaultValue = "") String methodName,
            @RequestParam(defaultValue = "0") int line,
            @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "500") int limit) throws IOException {
        return new SemanticTriageAndCache(
                SemanticExtractionConfig.defaults("http://127.0.0.1"))
                .candidates(Path.of(repository), new SemanticExtractionScope(
                        domain, module, packagePrefix, triageReason,
                        sourceFile, methodName, line, offset, limit));
    }

    private static String normalizeAiNodeUrl(String aiNodeUrl) {
        String normalized = aiNodeUrl.trim();
        if (Files.exists(Path.of("/.dockerenv"))
                || System.getenv().containsKey("container")) {
            normalized = normalized.replaceFirst(
                    "(?i)^http://(127\\.0\\.0\\.1|localhost)(?=[:/]|$)",
                    "http://host.docker.internal");
        }
        return AiNodeProvider.normalizeBaseUrl(normalized);
    }

    @PostMapping("/business-discovery")
    public BusinessDiscoverySummary businessDiscovery(
            @RequestParam String pipelineOutputDirectory,
            @RequestParam(defaultValue = "./business-discovery-output.jsonl") String output)
            throws Exception {
        return new BusinessDiscoveryAggregator().aggregate(
                Path.of(pipelineOutputDirectory), Path.of(output));
    }

    @PostMapping("/technology-agnostic-model")
    public AgnosticModelSummary technologyAgnosticModel(
            @RequestParam String pipelineOutputDirectory,
            @RequestParam(defaultValue = "./agnostic-model-output.jsonl") String output)
            throws Exception {
        return new AgnosticModelBuilder().build(
                Path.of(pipelineOutputDirectory), Path.of(output));
    }

    @PostMapping("/modernization-ddd")
    public ModernizationSummary modernizationDdd(
            @RequestParam String pipelineOutputDirectory,
            @RequestParam(defaultValue = "./modernization-output") String outputDirectory)
            throws Exception {
        return new ModernizationDddBuilder().build(
                Path.of(pipelineOutputDirectory), Path.of(outputDirectory));
    }

    @PostMapping("/documentation")
    public DocumentationSummary documentation(
            @RequestParam String pipelineOutputDirectory,
            @RequestParam(defaultValue = "./generated-documentation") String outputDirectory)
            throws Exception {
        return new DocumentationGenerator().generate(
                Path.of(pipelineOutputDirectory), Path.of(outputDirectory));
    }

    @PostMapping("/phase2/struts")
    public StrutsDiscoverySummary phase2Struts(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./struts_discovery.jsonl") String output)
            throws Exception {
        return new StrutsDiscoveryService().discover(Path.of(repository), Path.of(output));
    }

    @PostMapping("/phase2/ejb-cross-ear")
    public com.enterprise.discovery.framework.ejb.EjbDiscoverySummary phase2Ejb(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./ejb_discovery.jsonl") String output)
            throws Exception {
        return new EjbCrossEarDiscoveryService().discover(Path.of(repository), Path.of(output));
    }

    @PostMapping("/phase2/spring")
    public com.enterprise.discovery.framework.spring.SpringDiscoverySummary phase2Spring(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./spring_discovery.jsonl") String output)
            throws Exception {
        return new SpringFrameworkDiscoveryService().discover(Path.of(repository), Path.of(output));
    }

    @PostMapping("/phase3/db2/catalog")
    public com.enterprise.discovery.db2.model.Db2DiscoverySummary phase3Db2Catalog(
            @RequestParam(defaultValue = "OFFLINE_DDL") String mode,
            @RequestParam String directory,
            @RequestParam(defaultValue = "./db2_catalog.jsonl") String output)
            throws Exception {
        if (!"OFFLINE_DDL".equalsIgnoreCase(mode)
                && !"ONLINE_JDBC".equalsIgnoreCase(mode)) {
            throw new IllegalArgumentException(
                    "DB2_EXTRACTION_MODE must be OFFLINE_DDL or ONLINE_JDBC");
        }
        if ("ONLINE_JDBC".equalsIgnoreCase(mode)) {
            throw new UnsupportedOperationException(
                    "ONLINE_JDBC requires a configured DB2 DataSource and optional jcc dependency");
        }
        return new Db2DdlDiscoveryService().discover(Path.of(directory), Path.of(output));
    }

    @PostMapping("/phase3/db2/lineage")
    public LineageSummary phase3Db2Lineage(
            @RequestParam String repository,
            @RequestParam(defaultValue = "./sql_lineage.jsonl") String output)
            throws Exception {
        Path root = Path.of(repository);
        List<Path> sources;
        try (Stream<Path> paths = Files.walk(root)) {
            sources = paths.filter(Files::isRegularFile)
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase();
                        return name.endsWith(".java");
                    })
                    .limit(500000)
                    .toList();
        }
        return new Db2DynamicLineageService().parseBatch(sources, root, Path.of(output));
    }
}
