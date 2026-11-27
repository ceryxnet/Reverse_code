package com.enterprise.discovery.framework.struts;

import com.enterprise.discovery.common.checkpoint.Sha256;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

public final class StrutsDiscoveryService {
    private static final int BATCH_SIZE = 500;

    public StrutsDiscoverySummary discover(Path root, Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        Map<String, String> formTypes = new LinkedHashMap<>();
        Map<String, String> actionTargets = new LinkedHashMap<>();
        Set<String> globalForwardTargets = new LinkedHashSet<>();
        List<String> facts = new ArrayList<>();
        Totals totals = new Totals();

        try (var paths = Files.walk(root)) {
            var files = paths.filter(Files::isRegularFile)
                    .filter(path -> isStrutsOrWebSource(path))
                    .filter(path -> !isExcluded(root, path))
                    .limit(500000)
                    .toList();
            for (int start = 0; start < files.size(); start += BATCH_SIZE) {
                List<Path> batch = new ArrayList<>(files.subList(start,
                        Math.min(start + BATCH_SIZE, files.size())));
                for (Path path : batch) {
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    String sha = Sha256.hash(path);
                    try {
                        String name = path.getFileName().toString().toLowerCase();
                        if (name.endsWith(".jsp") || name.endsWith(".jspf")) {
                            totals.jspFiles++;
                            parseJsp(path, relative, sha, facts, actionTargets);
                        } else if (name.endsWith(".xml")) {
                            totals.xmlFiles++;
                            Document document = parseXml(path);
                            Element rootElement = document.getDocumentElement();
                            if (rootElement == null) continue;
                            String rootName = localName(rootElement).toLowerCase();
                            if (rootName.contains("struts-config")
                                    || relative.toLowerCase().contains("struts")) {
                                parseFormBeans(document, relative, sha, formTypes, facts, totals);
                                parseActions(document, relative, sha, actionTargets,
                                        globalForwardTargets, facts, totals);
                                parseGlobalForwards(document, relative, sha,
                                        globalForwardTargets, facts, totals);
                            }
                            if (rootName.contains("definitions")
                                    || relative.toLowerCase().contains("tiles")) {
                                parseTiles(document, relative, sha, facts);
                            }
                            if (rootName.contains("form-validation")
                                    || relative.toLowerCase().contains("validation")) {
                                parseValidation(document, relative, sha, formTypes, facts, totals);
                            }
                        }
                    } catch (Exception exception) {
                        totals.parseFailures++;
                        facts.add("{\"kind\":\"STRUTS_PARSE_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                    }
                }
                batch.clear();
                System.gc();
            }
        }

        for (String forward : actionTargets.keySet()) {
            if (!globalForwardTargets.contains(forward)
                    && !forward.startsWith("/")
                    && !forward.endsWith(".jsp")
                    && !forward.endsWith(".action")) {
                totals.unresolvedForwards++;
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String fact : facts) {
                writer.write(fact);
                writer.newLine();
            }
        }
        return new StrutsDiscoverySummary(totals.xmlFiles, totals.jspFiles,
                totals.formBeans, totals.actions, totals.forwards,
                totals.globalForwards, totals.navigationEdges,
                totals.validationRules, totals.unresolvedForwards,
                totals.parseFailures);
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

    private void parseFormBeans(Document document, String sourceFile, String sha,
                                Map<String, String> formTypes, List<String> facts,
                                Totals totals) {
        for (Element bean : elements(document, "form-bean")) {
            String name = attribute(bean, "name");
            String type = attribute(bean, "type");
            String dynamic = attribute(bean, "dynamic");
            if (name.isBlank()) continue;
            formTypes.put(name, type);
            totals.formBeans++;
            facts.add("{\"kind\":\"STRUTS_FORM_BEAN\",\"sourceFile\":\""
                    + escape(sourceFile) + "\",\"name\":\"" + escape(name)
                    + "\",\"type\":\"" + escape(type)
                    + "\",\"dynamic\":\"" + escape(dynamic)
                    + "\",\"sha256\":\"" + sha + "\"}");
        }
    }

    private void parseActions(Document document, String sourceFile, String sha,
                              Map<String, String> actionTargets,
                              Set<String> globalForwards, List<String> facts,
                              Totals totals) {
        for (Element action : elements(document, "action")) {
            String path = attribute(action, "path");
            String name = attribute(action, "name");
            String type = attribute(action, "type");
            String parameter = attribute(action, "parameter");
            String scope = attribute(action, "scope");
            String validate = attribute(action, "validate");
            if (path.isBlank()) continue;
            totals.actions++;
            List<String> forwards = new ArrayList<>();
            for (Element forward : descendants(action, "forward")) {
                totals.forwards++;
                totals.navigationEdges++;
                String forwardName = attribute(forward, "name");
                String forwardPath = attribute(forward, "path");
                boolean redirect = "true".equalsIgnoreCase(attribute(forward, "redirect"));
                forwards.add(forwardName);
                actionTargets.put(forwardName, forwardPath);
                facts.add("{\"kind\":\"STRUTS_NAVIGATION_EDGE\",\"sourceKind\":\"ACTION\",\"sourceName\":\""
                        + escape(path) + "\",\"targetKind\":\"FORWARD\",\"targetName\":\""
                        + escape(forwardPath) + "\",\"forwardName\":\""
                        + escape(forwardName) + "\",\"actionType\":\""
                        + escape(type) + "\",\"redirect\":" + redirect
                        + ",\"sourceFile\":\"" + escape(sourceFile)
                        + "\",\"sha256\":\"" + sha + "\"}");
            }
            facts.add("{\"kind\":\"STRUTS_ACTION\",\"sourceFile\":\""
                    + escape(sourceFile) + "\",\"path\":\"" + escape(path)
                    + "\",\"name\":\"" + escape(name)
                    + "\",\"type\":\"" + escape(type)
                    + "\",\"parameter\":\"" + escape(parameter)
                    + "\",\"scope\":\"" + escape(scope)
                    + "\",\"validate\":\"" + escape(validate)
                    + "\",\"forwards\":" + toJsonArray(forwards)
                    + ",\"sha256\":\"" + sha + "\"}");
        }
    }

    private void parseGlobalForwards(Document document, String sourceFile, String sha,
                                     Set<String> globalForwardTargets,
                                     List<String> facts, Totals totals) {
        for (Element group : elements(document, "global-forwards")) {
            for (Element forward : descendants(group, "forward")) {
                totals.globalForwards++;
                totals.navigationEdges++;
                String name = attribute(forward, "name");
                String path = attribute(forward, "path");
                globalForwardTargets.add(name);
                facts.add("{\"kind\":\"STRUTS_GLOBAL_FORWARD\",\"sourceFile\":\""
                        + escape(sourceFile) + "\",\"name\":\"" + escape(name)
                        + "\",\"path\":\"" + escape(path)
                        + "\",\"sha256\":\"" + sha + "\"}");
            }
        }
    }

    private void parseTiles(Document document, String sourceFile, String sha,
                            List<String> facts) {
        for (Element definition : elements(document, "definition")) {
            String name = attribute(definition, "name");
            String path = attribute(definition, "path");
            String extendsName = attribute(definition, "extends");
            facts.add("{\"kind\":\"TILE_DEFINITION\",\"sourceFile\":\""
                    + escape(sourceFile) + "\",\"name\":\"" + escape(name)
                    + "\",\"path\":\"" + escape(path)
                    + "\",\"extends\":\"" + escape(extendsName)
                    + "\",\"sha256\":\"" + sha + "\"}");
        }
    }

    private void parseValidation(Document document, String sourceFile, String sha,
                                 Map<String, String> formTypes, List<String> facts,
                                 Totals totals) {
        for (Element form : elements(document, "form")) {
            String formName = attribute(form, "name");
            for (Element field : descendants(form, "field")) {
                String fieldName = attribute(field, "property");
                for (Element validator : descendants(field, "field-validator")) {
                    totals.validationRules++;
                    String validatorType = attribute(validator, "type");
                    facts.add("{\"kind\":\"STRUTS_VALIDATION\",\"sourceFile\":\""
                            + escape(sourceFile) + "\",\"formName\":\"" + escape(formName)
                            + "\",\"formType\":\"" + escape(formTypes.getOrDefault(formName, ""))
                            + "\",\"fieldName\":\"" + escape(fieldName)
                            + "\",\"validatorType\":\"" + escape(validatorType)
                            + "\",\"sha256\":\"" + sha + "\"}");
                }
            }
        }
    }

    private void parseJsp(Path path, String sourceFile, String sha,
                          List<String> facts, Map<String, String> actionTargets) throws IOException {
        String content = Files.readString(path, StandardCharsets.UTF_8);
        List<String> forms = uniqueMatches(content,
                Pattern.compile("(?i)<(?:html:)?form[^>]+action=[\"']([^\"']+)"));
        List<String> links = uniqueMatches(content,
                Pattern.compile("(?i)<(?:html:)?link[^>]+(?:action|page)=[\"']([^\"']+)"));
        List<String> includes = uniqueMatches(content,
                Pattern.compile("(?i)<(?:jsp:include|tiles:insert)[^>]+(?:page|name)=[\"']([^\"']+)"));
        List<String> customTags = uniqueMatches(content,
                Pattern.compile("<([A-Za-z][\\w.-]*:[A-Za-z][\\w.-]*)"));
        List<String> scriptlets = uniqueMatches(content,
                Pattern.compile("(?s)<%=?(.{1,1000}?)%>"));
        facts.add("{\"kind\":\"JSP_SCREEN\",\"sourceFile\":\"" + escape(sourceFile)
                + "\",\"forms\":" + toJsonArray(forms)
                + ",\"links\":" + toJsonArray(links)
                + ",\"includes\":" + toJsonArray(includes)
                + ",\"customTags\":" + toJsonArray(customTags)
                + ",\"scriptlets\":" + toJsonArray(scriptlets)
                + ",\"sha256\":\"" + sha + "\"}");
        for (String form : forms) {
            actionTargets.put(form, form);
        }
    }

    private static boolean isStrutsOrWebSource(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        return name.endsWith(".xml") || name.endsWith(".jsp")
                || name.endsWith(".jspx") || name.endsWith(".jspf");
    }

    private static boolean isExcluded(Path root, Path path) {
        for (Path segment : root.relativize(path)) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")) return true;
        }
        return false;
    }

    private static List<Element> elements(Document document, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element
                    && localName.equals(localName(element))) result.add(element);
        }
        return result;
    }

    private static List<Element> descendants(Element parent, String localName) {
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
                .map(StrutsDiscoveryService::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static final class Totals {
        long xmlFiles;
        long jspFiles;
        long formBeans;
        long actions;
        long forwards;
        long globalForwards;
        long navigationEdges;
        long validationRules;
        long unresolvedForwards;
        long parseFailures;
    }
}
