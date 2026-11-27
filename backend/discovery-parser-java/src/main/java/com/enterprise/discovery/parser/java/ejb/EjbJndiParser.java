package com.enterprise.discovery.parser.java.ejb;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;
import com.github.javaparser.ast.expr.MethodCallExpr;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.Matcher;
import org.xml.sax.InputSource;
import java.io.StringReader;

public final class EjbJndiParser {
    private static final int BATCH_SIZE = 500;

    public EjbDiscoverySummary parseBatch(List<Path> sources, Path sourceRoot,
                                          Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long descriptors = 0;
        long bindings = 0;
        long javaFiles = 0;
        long ejbBeans = 0;
        long lookups = 0;
        long resolved = 0;
        long unresolved = 0;
        long parseFailures = 0;
        Map<String, String> jndiIndex = new LinkedHashMap<>();

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, sources.size());
                List<Path> batch = new ArrayList<>(sources.subList(start, end));
                for (Path source : batch) {
                    String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
                    String sha256 = Sha256.hash(source);
                    try {
                        if (isXml(source)) {
                            if (!isEjbRelatedXml(source)) continue;
                            Document document = parseXml(source);
                            String name = document.getDocumentElement().getNodeName().toLowerCase(Locale.ROOT);
                            if (name.contains("ejb") || source.getFileName().toString()
                                    .toLowerCase().contains("ejb")) {
                                descriptors++;
                            }
                            for (EjbBindingArtifact bean : parseEjbJar(document, relative, sha256)) {
                                ejbBeans++;
                                bindings++;
                                if (!bean.jndiName().isBlank()) jndiIndex.put(bean.jndiName(), bean.earName());
                                writer.write("{\"kind\":\"EJB_BINDING\"," + toJson(bean) + "}");
                                writer.newLine();
                            }
                            for (JndiLookupArtifact lookup : parseVendorBindings(document, relative, sha256, jndiIndex)) {
                                if (!"VENDOR_BINDING".equals(lookup.lookupExpression())) {
                                    lookups++;
                                    if (lookup.resolved()) resolved++;
                                    else unresolved++;
                                    writer.write("{\"kind\":\"JNDI_LOOKUP\"," + toLookupJson(lookup) + "}");
                                    writer.newLine();
                                }
                            }
                        } else if (isJava(source)) {
                            javaFiles++;
                            JavaFacts facts = parseJava(source, relative, sha256);
                            for (EjbBindingArtifact bean : facts.beans()) {
                                ejbBeans++;
                                if (!bean.jndiName().isBlank()) jndiIndex.put(bean.jndiName(), bean.earName());
                                writer.write("{\"kind\":\"EJB_BEAN\"," + toJson(bean) + "}");
                                writer.newLine();
                            }
                            for (JndiLookupArtifact lookup : facts.lookups()) {
                                lookups++;
                                JndiLookupArtifact resolvedLookup = new JndiLookupArtifact(
                                        lookup.sourceFile(), lookup.declaringType(), lookup.line(),
                                        lookup.jndiName(), lookup.lookupExpression(),
                                        jndiIndex.containsKey(lookup.jndiName()) || !lookup.jndiName().isBlank()
                                                && jndiIndex.keySet().stream().anyMatch(key ->
                                                lookup.jndiName().endsWith("/" + key)),
                                        lookup.earName());
                                if (resolvedLookup.resolved()) resolved++;
                                else unresolved++;
                                writer.write("{\"kind\":\"JNDI_LOOKUP\"," + toLookupJson(resolvedLookup) + "}");
                                writer.newLine();
                            }
                        }
                    } catch (Exception exception) {
                        parseFailures++;
                        writer.write("{\"kind\":\"EJB_PARSE_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                        writer.newLine();
                    }
                }
                batch.clear();
                System.gc();
            }
        }
        return new EjbDiscoverySummary(descriptors, bindings, javaFiles, ejbBeans,
                lookups, resolved, unresolved, parseFailures);
    }

    private List<EjbBindingArtifact> parseEjbJar(Document document, String sourceFile,
                                                 String sha256) {
        List<EjbBindingArtifact> beans = new ArrayList<>();
        for (Element element : elements(document, "session", "entity", "message-driven")) {
            String ejbName = childText(element, "ejb-name");
            if (ejbName.isBlank()) continue;
            String implementation = childText(element, "ejb-class");
            String home = childText(element, "home");
            String remote = childText(element, "remote");
            String local = childText(element, "local");
            String earName = inferEarName(sourceFile);
            beans.add(new EjbBindingArtifact(sourceFile, ejbName,
                    localName(element).toUpperCase(Locale.ROOT), implementation,
                    home, remote, local,
                    remote.isBlank() ? ejbName : remote,
                    earName, List.of(), sha256));
        }
        return beans;
    }

    private List<JndiLookupArtifact> parseVendorBindings(Document document, String sourceFile,
                                                         String sha256,
                                                         Map<String, String> jndiIndex) {
        List<JndiLookupArtifact> lookups = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (!(node instanceof Element element)) continue;
            Map<String, String> attributes = attributes(element);
            String jndiName = firstAttribute(attributes,
                    "jndiName", "jndiname", "bindingName", "jndi-name", "binding");
            String ejbName = firstAttribute(attributes, "ejbName", "ejbname", "name");
            if (jndiName.isBlank() && ejbName.isBlank()) continue;
            if (jndiName.isBlank()) jndiName = ejbName;
            jndiIndex.put(jndiName, inferEarName(sourceFile));
            boolean resolved = jndiIndex.containsKey(jndiName) || !jndiName.isBlank();
            lookups.add(new JndiLookupArtifact(sourceFile, ejbName, 0,
                    jndiName, "VENDOR_BINDING", resolved,
                    inferEarName(sourceFile)));
        }
        return lookups;
    }

    private JavaFacts parseJava(Path source, String relative, String sha256) throws IOException {
        List<EjbBindingArtifact> beans = new ArrayList<>();
        List<JndiLookupArtifact> lookups = new ArrayList<>();
        CompilationUnit unit = StaticJavaParser.parse(source);
        for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            String kind = null;
            for (AnnotationExpr annotation : type.getAnnotations()) {
                String name = simpleName(annotation.getNameAsString());
                if ("Stateless".equals(name)) kind = "STATELESS";
                if ("Stateful".equals(name)) kind = "STATEFUL";
                if ("Singleton".equals(name)) kind = "SINGLETON";
                if ("MessageDriven".equals(name)) kind = "MESSAGE_DRIVEN";
            }
            if (kind != null) {
                String ejbName = type.getNameAsString();
                beans.add(new EjbBindingArtifact(relative, ejbName, kind,
                        type.getFullyQualifiedName().orElse(ejbName),
                        "", "", "",
                        ejbName, inferEarName(relative), List.of(), sha256));
            }
        }
        for (FieldDeclaration field : unit.findAll(FieldDeclaration.class)) {
            for (AnnotationExpr annotation : field.getAnnotations()) {
                if ("EJB".equals(simpleName(annotation.getNameAsString()))) {
                    String jndiName = annotationValue(annotation);
                    if (!jndiName.isBlank()) {
                        lookups.add(new JndiLookupArtifact(relative,
                                containingType(field), field.getBegin()
                                .map(position -> position.line).orElse(0),
                                jndiName, "@" + annotation,
                                false, inferEarName(relative)));
                    }
                }
            }
        }
        for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            if ("lookup".equals(call.getNameAsString())
                    && call.getArguments().size() == 1
                    && call.getArgument(0).isStringLiteralExpr()) {
                String jndiName = call.getArgument(0).asStringLiteralExpr().getValue();
                lookups.add(new JndiLookupArtifact(relative,
                        containingType(call),
                        call.getBegin().map(position -> position.line).orElse(0),
                        jndiName, call.toString(),
                        false, inferEarName(relative)));
            }
        }
        return new JavaFacts(beans, lookups);
    }

    private static String containingType(com.github.javaparser.ast.Node node) {
        return node.findAncestor(ClassOrInterfaceDeclaration.class)
                .flatMap(type -> type.getFullyQualifiedName())
                .orElse(node.findAncestor(ClassOrInterfaceDeclaration.class)
                        .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""));
    }

    private static String annotationValue(AnnotationExpr annotation) {
        if (annotation.isNormalAnnotationExpr()) {
            for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
                if (List.of("name", "mappedName").contains(pair.getNameAsString())
                        && pair.getValue().isStringLiteralExpr()) {
                    return pair.getValue().asStringLiteralExpr().getValue();
                }
            }
        }
        if (annotation.isSingleMemberAnnotationExpr()
                && annotation.asSingleMemberAnnotationExpr().getMemberValue().isStringLiteralExpr()) {
            return annotation.asSingleMemberAnnotationExpr()
                    .getMemberValue().asStringLiteralExpr().getValue();
        }
        return "";
    }

    private Document parseXml(Path path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setExpandEntityReferences(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        var builder = factory.newDocumentBuilder();
        builder.setEntityResolver((publicId, systemId) ->
                new InputSource(new StringReader("")));
        return builder.parse(path.toFile());
    }

    private static boolean isXml(Path path) {
        String name = path.getFileName().toString().toLowerCase();
        return name.endsWith(".xml") || name.endsWith(".xmi");
    }

    private static boolean isJava(Path path) {
        return path.getFileName().toString().toLowerCase().endsWith(".java");
    }

    private static boolean isEjbRelatedXml(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        String fullPath = path.toString().replace('\\', '/').toLowerCase(Locale.ROOT);
        return name.equals("ejb-jar.xml")
                || name.equals("web.xml")
                || name.equals("application.xml")
                || name.equals("application-client.xml")
                || name.contains("ejb-jar")
                || name.contains("ejb")
                || name.contains("weblogic")
                || name.contains("jboss")
                || fullPath.contains("/meta-inf/") && name.endsWith(".xmi")
                || fullPath.contains("/web-inf/") && name.endsWith(".xmi");
    }

    private static String inferEarName(String sourceFile) {
        String lower = sourceFile.toLowerCase(Locale.ROOT);
        if (lower.contains("ear")) {
            Matcher matcher = Pattern.compile("(?i)([^/]*ear[^/]*)").matcher(sourceFile);
            if (matcher.find()) return matcher.group(1);
        }
        return "";
    }

    private static String childText(Element parent, String localName) {
        for (Element element : descendantsList(parent, localName)) {
            return element.getTextContent().trim();
        }
        return "";
    }

    private static List<Element> elements(Document document, String... names) {
        List<String> allowed = List.of(names);
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element
                    && allowed.contains(localName(element))) result.add(element);
        }
        return result;
    }

    private static List<Element> descendantsList(Element parent, String localName) {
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

    private static Map<String, String> attributes(Element element) {
        Map<String, String> result = new LinkedHashMap<>();
        var nodes = element.getAttributes();
        for (int index = 0; index < nodes.getLength(); index++) {
            var attribute = nodes.item(index);
            result.put(attribute.getNodeName(), attribute.getNodeValue());
        }
        return result;
    }

    private static String firstAttribute(Map<String, String> attributes, String... names) {
        for (String name : names) {
            for (var entry : attributes.entrySet()) {
                if (entry.getKey().equalsIgnoreCase(name)
                        || entry.getKey().toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT))) {
                    return entry.getValue();
                }
            }
        }
        return "";
    }

    private static String simpleName(String qualified) {
        int separator = qualified.lastIndexOf('.');
        return separator >= 0 ? qualified.substring(separator + 1) : qualified;
    }

    private static String toJson(EjbBindingArtifact bean) {
        return "\"sourceFile\":\"" + escape(bean.sourceFile())
                + "\",\"ejbName\":\"" + escape(bean.ejbName())
                + "\",\"ejbKind\":\"" + escape(bean.ejbKind())
                + "\",\"implementationType\":\"" + escape(bean.implementationType())
                + "\",\"homeInterface\":\"" + escape(bean.homeInterface())
                + "\",\"remoteInterface\":\"" + escape(bean.remoteInterface())
                + "\",\"localInterface\":\"" + escape(bean.localInterface())
                + "\",\"jndiName\":\"" + escape(bean.jndiName())
                + "\",\"earName\":\"" + escape(bean.earName())
                + "\",\"sha256\":\"" + escape(bean.sha256()) + "\"";
    }

    private static String toLookupJson(JndiLookupArtifact lookup) {
        return "\"sourceFile\":\"" + escape(lookup.sourceFile())
                + "\",\"declaringType\":\"" + escape(lookup.declaringType())
                + "\",\"line\":" + lookup.line()
                + ",\"jndiName\":\"" + escape(lookup.jndiName())
                + "\",\"lookupExpression\":\"" + escape(lookup.lookupExpression())
                + "\",\"resolved\":" + lookup.resolved()
                + ",\"earName\":\"" + escape(lookup.earName()) + "\"";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private record JavaFacts(List<EjbBindingArtifact> beans,
                             List<JndiLookupArtifact> lookups) {
    }
}
