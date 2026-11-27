package com.enterprise.legacy.pipeline.web;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class StrutsWebDiscoveryService {
    private static final String CHECKPOINT_SUFFIX = ".web-discovery-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".web-facts.jsonl";

    public WebDiscoverySummary discover(Path sourceRoot, Path outputDirectory) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Source root is not a directory: " + root);
        }
        Files.createDirectories(outputDirectory);

        Path checkpoint = outputDirectory.resolve(root.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(root.getFileName() + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();

        DiscoveryTotals totals = new DiscoveryTotals();
        List<String> jsonLines = new ArrayList<>();
        Map<String, StrutsActionFact> actionPaths = new LinkedHashMap<>();
        Map<String, TileFact> tiles = new LinkedHashMap<>();
        Map<String, List<String>> existingFacts = readExistingFacts(jsonl);

        try (var walk = Files.walk(root)) {
            var files = walk.filter(Files::isRegularFile)
                    .filter(path -> !isExcluded(root, path))
                    .filter(path -> isXml(path) || isJsp(path))
                    .filter(path -> !path.toAbsolutePath().normalize().startsWith(outputDirectory.toAbsolutePath().normalize()));

            for (Path path : (Iterable<Path>) files::iterator) {
                String relative = relative(root, path);
                String sha256 = hashFile(path);
                if (sha256.equals(prior.get(relative))) {
                    totals.unchangedFiles++;
                    current.put(relative, sha256);
                    if (isXml(path)) totals.xmlFiles++;
                    List<String> preserved = existingFacts.getOrDefault(relative, List.of());
                    jsonLines.addAll(preserved);
                    for (String line : preserved) {
                        if (line.contains("\"kind\":\"STRUTS_ACTION\"")) totals.actions++;
                        if (line.contains("\"kind\":\"FORM_BEAN\"")) totals.formBeans++;
                        if (line.contains("\"kind\":\"TILE\"")) totals.tiles++;
                        if (line.contains("\"kind\":\"VALIDATION\"")) totals.validations++;
                        if (line.contains("\"kind\":\"JSP\"")) totals.jspFiles++;
                    }
                    continue;
                }

                try {
                    if (isXml(path)) {
                        totals.xmlFiles++;
                        Document document = parseXml(path);
                        Element documentElement = document.getDocumentElement();
                        String name = documentElement.getNodeName();
                        if (name.contains("struts-config")) {
                            for (FormBeanFact form : parseFormBeans(document, relative)) {
                                totals.formBeans++;
                                jsonLines.add("{\"kind\":\"FORM_BEAN\"," + toJson(form) + "}");
                            }
                            for (StrutsActionFact action : parseActions(document, relative)) {
                                totals.actions++;
                                actionPaths.put(action.path(), action);
                                jsonLines.add("{\"kind\":\"STRUTS_ACTION\"," + toJson(action) + "}");
                            }
                        } else if (name.contains("tiles-definitions")
                                || lowerName(path).contains("tiles")) {
                            for (TileFact tile : parseTiles(document, relative)) {
                                totals.tiles++;
                                tiles.put(tile.name(), tile);
                                jsonLines.add("{\"kind\":\"TILE\"," + toJson(tile) + "}");
                            }
                        } else if (name.contains("form-validation")
                                || lowerName(path).contains("validation")) {
                            for (ValidationFact validation : parseValidations(document, relative)) {
                                totals.validations++;
                                jsonLines.add("{\"kind\":\"VALIDATION\"," + toJson(validation) + "}");
                            }
                        }
                    } else {
                        totals.jspFiles++;
                        JspFact jsp = parseJsp(path, relative);
                        jsonLines.add("{\"kind\":\"JSP\"," + toJson(jsp) + "}");
                    }
                } catch (Exception exception) {
                    totals.parseFailures++;
                    jsonLines.add("{\"kind\":\"WEB_PARSE_FAILURE\",\"sourceFile\":\""
                            + escape(relative) + "\",\"error\":\""
                            + escape(exception.getClass().getSimpleName() + ": " + exception.getMessage())
                            + "\"}");
                }
                current.put(relative, sha256);
                writeCheckpoint(checkpoint, current);
            }
        }

        totals.unresolvedForwards = countUnresolvedForwards(actionPaths, tiles);
        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : jsonLines) {
                writer.write(line);
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, current);
        return new WebDiscoverySummary(totals.xmlFiles, totals.jspFiles, totals.actions,
                totals.formBeans, totals.tiles, totals.validations, totals.unresolvedForwards,
                totals.unchangedFiles, totals.parseFailures);
    }

    private List<FormBeanFact> parseFormBeans(Document document, String sourceFile) {
        List<FormBeanFact> facts = new ArrayList<>();
        for (Element element : elements(document, "form-bean")) {
            facts.add(new FormBeanFact(sourceFile,
                    attribute(element, "name"), attribute(element, "type")));
        }
        return facts;
    }

    private List<StrutsActionFact> parseActions(Document document, String sourceFile) {
        List<StrutsActionFact> facts = new ArrayList<>();
        for (Element action : elements(document, "action")) {
            List<StrutsForwardFact> forwards = new ArrayList<>();
            for (Element forward : descendants(action, "forward")) {
                forwards.add(new StrutsForwardFact(
                        attribute(forward, "name"),
                        attribute(forward, "path"),
                        attribute(forward, "redirect")));
            }
            facts.add(new StrutsActionFact(
                    sourceFile,
                    attribute(action, "path"),
                    attribute(action, "name"),
                    attribute(action, "type"),
                    attribute(action, "parameter"),
                    attribute(action, "scope"),
                    attribute(action, "input"),
                    attribute(action, "validate"),
                    forwards));
        }
        return facts;
    }

    private List<TileFact> parseTiles(Document document, String sourceFile) {
        List<TileFact> facts = new ArrayList<>();
        for (Element definition : elements(document, "definition")) {
            Map<String, String> attributes = new LinkedHashMap<>();
            for (Element put : descendants(definition, "put")) {
                attributes.put(attribute(put, "name"), attribute(put, "value"));
            }
            facts.add(new TileFact(
                    sourceFile,
                    attribute(definition, "name"),
                    attribute(definition, "path"),
                    attribute(definition, "extends"),
                    attributes));
        }
        return facts;
    }

    private List<ValidationFact> parseValidations(Document document, String sourceFile) {
        List<ValidationFact> facts = new ArrayList<>();
        for (Element form : elements(document, "form")) {
            String formName = attribute(form, "name");
            for (Element field : descendants(form, "field")) {
                List<String> validators = new ArrayList<>();
                List<String> dependencies = new ArrayList<>();
                for (Element validator : descendants(field, "field-validator")) {
                    String type = attribute(validator, "type");
                    if (!type.isBlank()) {
                        validators.add(type);
                    }
                    for (Element arg : descendants(validator, "arg")) {
                        String key = attribute(arg, "key");
                        if (!key.isBlank()) {
                            dependencies.add(key);
                        }
                    }
                }
                facts.add(new ValidationFact(
                        sourceFile,
                        formName,
                        attribute(field, "indexedListProperty"),
                        attribute(field, "property"),
                        validators,
                        dependencies));
            }
        }
        return facts;
    }

    private JspFact parseJsp(Path path, String relative) throws IOException {
        String content = Files.readString(path, StandardCharsets.UTF_8);
        List<String> tags = uniqueMatches(content,
                Pattern.compile("<([a-zA-Z][\\w-]*:[a-zA-Z][\\w-]*)"));
        List<String> forms = uniqueMatches(content,
                Pattern.compile("(?i)<(?:html:)?form[^>]*(?:action|formAction)=[\"']([^\"']+)"));
        List<String> actions = uniqueMatches(content,
                Pattern.compile("(?i)(?:action|href)=[\"']([^\"']*\\.do(?:\\?[^\"']*)?)[\"']"));
        List<String> forwards = uniqueMatches(content,
                Pattern.compile("(?i)(?:forward|action)=[\"']([^\"']+)[\"']"));
        List<String> scriptlets = uniqueMatches(content,
                Pattern.compile("(?s)<%=?(.{1,500}?)%>"));
        return new JspFact(relative,
                title(content),
                tags,
                forms,
                actions,
                forwards,
                scriptlets);
    }

    private Document parseXml(Path path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(false);
        factory.setExpandEntityReferences(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder().parse(path.toFile());
    }

    private List<Element> elements(Document document, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element
                    && localName.equals(localName(element))) {
                result.add(element);
            }
        }
        return result;
    }

    private List<Element> descendants(Element parent, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = parent.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element
                    && localName.equals(localName(element))) {
                result.add(element);
            }
        }
        return result;
    }

    private static String localName(Element element) {
        String localName = element.getLocalName();
        return localName == null ? element.getNodeName() : localName;
    }

    private static String attribute(Element element, String name) {
        if (element.hasAttribute(name)) {
            return element.getAttribute(name);
        }
        return "";
    }

    private long countUnresolvedForwards(Map<String, StrutsActionFact> actions,
                                         Map<String, TileFact> tiles) {
        long unresolved = 0;
        for (StrutsActionFact action : actions.values()) {
            for (StrutsForwardFact forward : action.forwards()) {
                if (!forward.path().isBlank()
                        && !forward.path().startsWith("/")
                        && actions.values().stream().noneMatch(candidate ->
                        forward.path().equals(candidate.path()))
                        && !tiles.containsKey(forward.path())
                        && !forward.path().endsWith(".jsp")) {
                    unresolved++;
                }
            }
        }
        return unresolved;
    }

    private static String title(String content) {
        Matcher matcher = Pattern.compile("(?is)<title[^>]*>(.*?)</title>")
                .matcher(content);
        return matcher.find() ? matcher.group(1).trim() : "";
    }

    private static List<String> uniqueMatches(String content, Pattern pattern) {
        Map<String, String> unique = new LinkedHashMap<>();
        Matcher matcher = pattern.matcher(content);
        while (matcher.find()) {
            String value = matcher.groupCount() > 0
                    ? matcher.group(1).trim() : matcher.group().trim();
            if (!value.isBlank()) {
                unique.put(value, value);
            }
        }
        return List.copyOf(unique.keySet());
    }

    private static boolean isXml(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        return name.endsWith(".xml") || name.endsWith(".xmi");
    }

    private static boolean isJsp(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        return name.endsWith(".jsp") || name.endsWith(".jspx");
    }

    private static String lowerName(Path path) {
        return path.getFileName().toString().toLowerCase();
    }

    private boolean isExcluded(Path root, Path path) {
        for (Path segment : root.relativize(path)) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")) {
                return true;
            }
        }
        return false;
    }

    private Map<String, List<String>> readExistingFacts(Path jsonl) throws IOException {
        Map<String, List<String>> facts = new LinkedHashMap<>();
        if (!Files.exists(jsonl)) {
            return facts;
        }
        Pattern sourceFile = Pattern.compile("\"sourceFile\":\"(.*?)\"");
        try (BufferedReader reader = Files.newBufferedReader(jsonl, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                Matcher matcher = sourceFile.matcher(line);
                if (matcher.find()) {
                    facts.computeIfAbsent(matcher.group(1), key -> new ArrayList<>()).add(line);
                }
            }
        }
        return facts;
    }

    private static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private Map<String, String> readCheckpoint(Path checkpoint) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(checkpoint)) {
            return values;
        }
        try (BufferedReader reader = Files.newBufferedReader(checkpoint, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int separator = line.indexOf('\t');
                if (separator > 0) {
                    values.put(line.substring(0, separator), line.substring(separator + 1));
                }
            }
        }
        return values;
    }

    private void writeCheckpoint(Path checkpoint, Map<String, String> current) throws IOException {
        try (BufferedWriter writer = Files.newBufferedWriter(checkpoint, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (var entry : current.entrySet()) {
                writer.write(entry.getKey());
                writer.write('\t');
                writer.write(entry.getValue());
                writer.newLine();
            }
        }
    }

    private String hashFile(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (DigestInputStream input = new DigestInputStream(
                    Files.newInputStream(path), digest)) {
                byte[] buffer = new byte[1024 * 1024];
                while (input.read(buffer) != -1) {
                    // Stream in bounded 1 MB chunks.
                }
            }
            return hex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder result = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            result.append(Character.forDigit((value >>> 4) & 0xf, 16));
            result.append(Character.forDigit(value & 0xf, 16));
        }
        return result.toString();
    }

    private static String toJson(FormBeanFact fact) {
        return "\"sourceFile\":\"" + escape(fact.sourceFile())
                + "\",\"name\":\"" + escape(fact.name())
                + "\",\"type\":\"" + escape(fact.type()) + "\"}";
    }

    private static String toJson(StrutsActionFact fact) {
        StringBuilder json = new StringBuilder();
        json.append("\"sourceFile\":\"").append(escape(fact.sourceFile()))
                .append("\",\"path\":\"").append(escape(fact.path()))
                .append("\",\"name\":\"").append(escape(fact.name()))
                .append("\",\"type\":\"").append(escape(fact.type()))
                .append("\",\"parameter\":\"").append(escape(fact.parameter()))
                .append("\",\"scope\":\"").append(escape(fact.scope()))
                .append("\",\"input\":\"").append(escape(fact.input()))
                .append("\",\"validate\":\"").append(escape(fact.validate()))
                .append("\",\"forwards\":[");
        List<String> forwards = fact.forwards().stream().map(forward ->
                "{\"name\":\"" + escape(forward.name())
                        + "\",\"path\":\"" + escape(forward.path())
                        + "\",\"redirect\":\"" + escape(forward.redirect()) + "\"}")
                .toList();
        json.append(String.join(",", forwards)).append("]}");
        return json.toString();
    }

    private static String toJson(TileFact fact) {
        List<String> attributes = fact.attributes().entrySet().stream()
                .map(entry -> "\"" + escape(entry.getKey()) + "\":\""
                        + escape(entry.getValue()) + "\"").toList();
        return "\"sourceFile\":\"" + escape(fact.sourceFile())
                + "\",\"name\":\"" + escape(fact.name())
                + "\",\"path\":\"" + escape(fact.path())
                + "\",\"extends\":\"" + escape(fact.extendsName())
                + "\",\"attributes\":{" + String.join(",", attributes) + "}";
    }

    private static String toJson(ValidationFact fact) {
        return "\"sourceFile\":\"" + escape(fact.sourceFile())
                + "\",\"formName\":\"" + escape(fact.formName())
                + "\",\"field\":\"" + escape(fact.field())
                + "\",\"property\":\"" + escape(fact.property())
                + "\",\"validators\":" + toStringArray(fact.validators())
                + ",\"dependencies\":" + toStringArray(fact.dependencies()) + "}";
    }

    private static String toJson(JspFact fact) {
        return "\"sourceFile\":\"" + escape(fact.sourceFile())
                + "\",\"title\":\"" + escape(fact.title())
                + "\",\"customTags\":" + toStringArray(fact.customTags())
                + ",\"forms\":" + toStringArray(fact.forms())
                + ",\"actions\":" + toStringArray(fact.actions())
                + ",\"forwards\":" + toStringArray(fact.forwards())
                + ",\"scriptlets\":" + toStringArray(fact.scriptlets()) + "}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(StrutsWebDiscoveryService::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder escaped = new StringBuilder();
        for (char character : value.toCharArray()) {
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\t' -> escaped.append("\\t");
                case '\r' -> escaped.append("\\r");
                case '\n' -> escaped.append("\\n");
                default -> escaped.append(character);
            }
        }
        return escaped.toString();
    }

    private static final class DiscoveryTotals {
        long xmlFiles;
        long jspFiles;
        long actions;
        long formBeans;
        long tiles;
        long validations;
        long unresolvedForwards;
        long unchangedFiles;
        long parseFailures;
    }
}
