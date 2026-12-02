package com.enterprise.discovery.parser.java.web;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.expr.AnnotationExpr;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.charset.CodingErrorAction;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

public final class StrutsXmlAndJspParser {
    private static final int BATCH_SIZE = 500;
    private final ObjectMapper objectMapper;

    public StrutsXmlAndJspParser(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public WebDiscoverySummary parseBatch(List<Path> sourceFiles, Path sourceRoot,
                                          Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long xmlFiles = 0;
        long jspFiles = 0;
        long actions = 0;
        long servlets = 0;
        long forwards = 0;
        long validationRules = 0;
        long unresolvedForwards = 0;
        long parseFailures = 0;

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            Map<String, String> actionPaths = new LinkedHashMap<>();
            for (int start = 0; start < sourceFiles.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, sourceFiles.size());
                List<Path> batch = new ArrayList<>(sourceFiles.subList(start, end));
                for (Path source : batch) {
                    String name = source.getFileName().toString().toLowerCase();
                    String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
                    String sha256 = Sha256.hash(source);
                    try {
                        if (name.endsWith(".jsp") || name.endsWith(".jspx")) {
                            jspFiles++;
                            for (String line : parseJsp(relative, source, sha256)) {
                                writer.write(line);
                                writer.newLine();
                            }
                        } else if (name.endsWith(".xml")) {
                            xmlFiles++;
                            Document document = parseXml(source);
                            if (documentName(document).contains("struts")) {
                                for (StrutsActionArtifact action : parseActions(document, relative, sha256)) {
                                    actions++;
                                    forwards += action.forwards().size();
                                    actionPaths.put(action.actionPath(), action.actionPath());
                                    writer.write(objectMapper.writeValueAsString(action));
                                    writer.newLine();
                                }
                            }
                            if (documentName(document).contains("web-app")
                                    || name.equals("web.xml")) {
                                for (ServletArtifact servlet :
                                        parseServlets(document, relative, sha256)) {
                                    servlets++;
                                    writer.write(objectMapper.writeValueAsString(servlet));
                                    writer.newLine();
                                }
                            }
                            if (documentName(document).contains("validation")
                                    || relative.toLowerCase().contains("validation")) {
                                for (String rule : parseValidation(document, relative, sha256)) {
                                    validationRules++;
                                    writer.write(rule);
                                    writer.newLine();
                                }
                            }
                        } else if (name.endsWith(".java")) {
                            for (ServletArtifact servlet :
                                    parseServletJava(source, relative, sha256)) {
                                servlets++;
                                writer.write(objectMapper.writeValueAsString(servlet));
                                writer.newLine();
                            }
                        }
                    } catch (Exception exception) {
                        parseFailures++;
                        writer.write("{\"kind\":\"WEB_PARSE_FAILURE\",\"sourceFile\":\""
                                + escapeJson(relative) + "\",\"error\":\""
                                + escapeJson(exception.getMessage()) + "\"}");
                        writer.newLine();
                    }
                }
                batch.clear();
                System.gc();
            }
        }
        return new WebDiscoverySummary(xmlFiles, jspFiles, actions, servlets, forwards,
                validationRules, unresolvedForwards, parseFailures);
    }

    private Document parseXml(Path path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        factory.setExpandEntityReferences(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setEntityResolver((publicId, systemId) ->
                new InputSource(new StringReader("")));
        return builder.parse(path.toFile());
    }

    private String documentName(Document document) {
        return document.getDocumentElement() == null
                ? "" : document.getDocumentElement().getNodeName().toLowerCase();
    }

    private List<StrutsActionArtifact> parseActions(Document document, String sourceFile,
                                                    String sha256) {
        List<StrutsActionArtifact> actions = new ArrayList<>();
        for (Element action : elements(document, "action")) {
            List<StrutsForwardArtifact> forwards = new ArrayList<>();
            for (Element forward : descendants(action, "forward")) {
                forwards.add(new StrutsForwardArtifact(
                        attribute(forward, "name"),
                        attribute(forward, "path"),
                        "true".equalsIgnoreCase(attribute(forward, "redirect"))));
            }
            actions.add(new StrutsActionArtifact(
                    sourceFile,
                    attribute(action, "path"),
                    attribute(action, "name"),
                    attribute(action, "type"),
                    attribute(action, "name"),
                    attribute(action, "input"),
                    forwards,
                    sha256));
        }
        return actions;
    }

    private List<String> parseValidation(Document document, String sourceFile,
                                         String sha256) {
        List<String> rules = new ArrayList<>();
        for (Element form : elements(document, "form")) {
            String formName = attribute(form, "name");
            for (Element field : descendants(form, "field")) {
                String fieldName = attribute(field, "property");
                for (Element validator : descendants(field, "field-validator")) {
                    rules.add("{\"kind\":\"WEB_VALIDATION\",\"sourceFile\":\""
                            + escapeJson(sourceFile)
                            + "\",\"formName\":\"" + escapeJson(formName)
                            + "\",\"fieldName\":\"" + escapeJson(fieldName)
                            + "\",\"validatorType\":\"" + escapeJson(attribute(validator, "type"))
                            + "\",\"sha256\":\"" + sha256 + "\"}");
                }
            }
        }
        return rules;
    }

    private List<ServletArtifact> parseServlets(
            Document document, String sourceFile, String sha256) {
        Map<String, List<String>> patterns = new LinkedHashMap<>();
        for (Element mapping : elements(document, "servlet-mapping")) {
            String servletName = childText(mapping, "servlet-name");
            for (Element pattern : descendants(mapping, "url-pattern")) {
                String value = pattern.getTextContent().trim();
                if (!servletName.isBlank() && !value.isBlank()) {
                    patterns.computeIfAbsent(servletName, ignored ->
                            new ArrayList<>()).add(value);
                }
            }
        }
        List<ServletArtifact> servlets = new ArrayList<>();
        for (Element servlet : elements(document, "servlet")) {
            String name = childText(servlet, "servlet-name");
            String servletClass = childText(servlet, "servlet-class");
            if (name.isBlank() || servletClass.isBlank()) continue;
            servlets.add(new ServletArtifact(
                    sourceFile, name, servletClass,
                    List.copyOf(patterns.getOrDefault(name, List.of())),
                    List.of(),
                    childText(servlet, "load-on-startup"),
                    "WEB_XML", sha256));
        }
        return servlets;
    }

    private List<ServletArtifact> parseServletJava(
            Path source, String relative, String sha256) throws IOException {
        byte[] bytes = Files.readAllBytes(source);
        String content = new String(bytes, StandardCharsets.UTF_8);
        if (!content.contains("Servlet")) return List.of();
        var unit = StaticJavaParser.parse(content);
        List<ServletArtifact> servlets = new ArrayList<>();
        for (var type : unit.findAll(
                com.github.javaparser.ast.body.ClassOrInterfaceDeclaration.class)) {
            boolean servletType = type.getExtendedTypes().stream()
                    .map(Object::toString)
                    .anyMatch(name -> name.endsWith("HttpServlet")
                            || name.endsWith("GenericServlet"));
            AnnotationExpr webServlet = type.getAnnotations().stream()
                    .filter(annotation ->
                            "WebServlet".equals(simpleName(annotation.getNameAsString())))
                    .findFirst().orElse(null);
            if (!servletType && webServlet == null) continue;
            String className = type.getFullyQualifiedName()
                    .orElse(type.getNameAsString());
            List<String> patterns = webServlet == null
                    ? List.of()
                    : annotationValues(webServlet, "urlPatterns", "value");
            String name = webServlet == null
                    ? type.getNameAsString()
                    : annotationValue(webServlet, "name");
            servlets.add(new ServletArtifact(
                    relative, name.isBlank() ? type.getNameAsString() : name,
                    className, patterns,
                    type.getMethods().stream()
                            .map(method -> method.getNameAsString())
                            .filter(method -> List.of("doGet", "doPost", "doPut",
                                    "doDelete", "doOptions", "service", "init",
                                    "destroy").contains(method))
                            .distinct().sorted().toList(),
                    "",
                    webServlet == null ? "CLASS" : "ANNOTATION",
                    sha256));
        }
        return servlets;
    }

    private String childText(Element parent, String name) {
        for (Element element : descendants(parent, name)) {
            return element.getTextContent().trim();
        }
        return "";
    }

    private static String simpleName(String name) {
        int separator = name.lastIndexOf('.');
        return separator >= 0 ? name.substring(separator + 1) : name;
    }

    private static String annotationValue(AnnotationExpr annotation, String key) {
        if (!annotation.isNormalAnnotationExpr()) return "";
        return annotation.asNormalAnnotationExpr().getPairs().stream()
                .filter(pair -> pair.getNameAsString().equals(key))
                .map(pair -> pair.getValue())
                .filter(com.github.javaparser.ast.expr.Expression::isStringLiteralExpr)
                .map(value -> value.asStringLiteralExpr().getValue())
                .findFirst().orElse("");
    }

    private static List<String> annotationValues(
            AnnotationExpr annotation, String... keys) {
        List<String> result = new ArrayList<>();
        if (annotation.isSingleMemberAnnotationExpr()) {
            var value = annotation.asSingleMemberAnnotationExpr().getMemberValue();
            collectAnnotationStrings(value, result);
        }
        if (annotation.isNormalAnnotationExpr()) {
            for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
                if (List.of(keys).contains(pair.getNameAsString())) {
                    collectAnnotationStrings(pair.getValue(), result);
                }
            }
        }
        return result;
    }

    private static void collectAnnotationStrings(
            com.github.javaparser.ast.expr.Expression expression,
            List<String> values) {
        if (expression.isStringLiteralExpr()) {
            values.add(expression.asStringLiteralExpr().getValue());
        } else if (expression.isArrayInitializerExpr()) {
            for (var item : expression.asArrayInitializerExpr().getValues()) {
                collectAnnotationStrings(item, values);
            }
        }
    }

    private List<String> parseJsp(String sourceFile, Path source, String sha256) throws IOException {
        var decoder = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPLACE)
                .onUnmappableCharacter(CodingErrorAction.REPLACE);
        String content;
        try (var input = new InputStreamReader(Files.newInputStream(source), decoder)) {
            var characters = new char[8192];
            int count;
            var builder = new StringBuilder();
            while ((count = input.read(characters)) >= 0) {
                builder.append(characters, 0, count);
            }
            content = builder.toString();
        }
        List<String> facts = new ArrayList<>();
        facts.add("{\"kind\":\"JSP\",\"sourceFile\":\"" + escapeJson(sourceFile)
                + "\",\"sha256\":\"" + sha256
                + "\",\"customTags\":" + toJsonArray(uniqueMatches(content,
                        Pattern.compile("<([A-Za-z][\\w.-]*:[A-Za-z][\\w.-]*)")))
                + ",\"forms\":" + toJsonArray(uniqueMatches(content,
                        Pattern.compile("(?i)<(?:html:)?form[^>]+(?:action|formAction)=[\"']([^\"']+)")))
                + ",\"forwards\":" + toJsonArray(uniqueMatches(content,
                        Pattern.compile("(?i)<jsp:forward[^>]+page=[\"']([^\"']+)")))
                + "}");
        return facts;
    }

    private List<Element> elements(Document document, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element
                    && localName.equals(localName(element))) result.add(element);
        }
        return result;
    }

    private List<Element> descendants(Element parent, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element
                    && localName.equals(localName(element))) result.add(element);
        }
        return result;
    }

    private static String localName(Element element) {
        String name = element.getLocalName();
        return name == null ? element.getNodeName() : name;
    }

    private static String attribute(Element element, String name) {
        return element.hasAttribute(name) ? element.getAttribute(name) : "";
    }

    private static List<String> uniqueMatches(String content, Pattern pattern) {
        Map<String, String> unique = new LinkedHashMap<>();
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            String value = matcher.groupCount() > 0
                    ? matcher.group(1).trim() : matcher.group().trim();
            if (!value.isBlank()) unique.put(value, value);
        }
        return List.copyOf(unique.keySet());
    }

    private static String toJsonArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(StrutsXmlAndJspParser::escapeJson).toList()) + "\"]";
    }

    private static String escapeJson(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }
}
