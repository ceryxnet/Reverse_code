package com.enterprise.legacy.pipeline.ejb;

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
import java.util.Locale;
import java.util.Map;

public final class EjbJndiDiscoveryService {
    private static final String CHECKPOINT_SUFFIX = ".ejb-jndi-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".ejb-jndi.jsonl";

    public EjbDiscoverySummary discover(Path sourceRoot, Path outputDirectory) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Source root is not a directory: " + root);
        }
        Files.createDirectories(outputDirectory);

        Path checkpoint = outputDirectory.resolve(root.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(root.getFileName() + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();
        List<String> facts = new ArrayList<>();
        Map<String, EjbBeanFact> beansByName = new LinkedHashMap<>();
        Map<String, JndiBindingFact> bindingsByName = new LinkedHashMap<>();
        List<JndiLookupFact> lookups = new ArrayList<>();
        Totals totals = new Totals();

        try (var walk = Files.walk(root)) {
            var files = walk.filter(Files::isRegularFile)
                    .filter(path -> !isExcluded(root, path))
                    .filter(path -> isXml(path) || isJava(path))
                    .filter(path -> !path.toAbsolutePath().normalize()
                            .startsWith(outputDirectory.toAbsolutePath().normalize()));

            for (Path path : (Iterable<Path>) files::iterator) {
                String relative = relative(root, path);
                String sha256 = hashFile(path);
                if (sha256.equals(prior.get(relative))) {
                    totals.unchanged++;
                    current.put(relative, sha256);
                    continue;
                }

                try {
                    if (isXml(path)) {
                        Document document = parseXml(path);
                        String name = document.getDocumentElement().getNodeName().toLowerCase(Locale.ROOT);
                        if (name.contains("ejb-jar") || lowerName(path).equals("ejb-jar.xml")) {
                            totals.descriptorFiles++;
                            for (EjbBeanFact bean : parseEjbJar(document, relative)) {
                                totals.beans++;
                                beansByName.put(bean.ejbName(), bean);
                                facts.add("{\"kind\":\"EJB_BEAN\"," + toJson(bean) + "}");
                            }
                        } else if (name.contains("ejb") || lowerName(path).contains("ejb")
                                || lowerName(path).contains("ibm")) {
                            totals.bindingFiles++;
                            for (JndiBindingFact binding : parseVendorBindings(document, relative)) {
                                totals.bindings++;
                                bindingsByName.put(binding.jndiName(), binding);
                                facts.add("{\"kind\":\"JNDI_BINDING\"," + toJson(binding) + "}");
                            }
                        }
                    } else {
                        totals.javaFiles++;
                        JavaEjbFacts javaFacts = parseJava(path, relative);
                        for (EjbBeanFact bean : javaFacts.beans()) {
                            totals.beans++;
                            beansByName.put(bean.ejbName(), bean);
                            facts.add("{\"kind\":\"EJB_BEAN\"," + toJson(bean) + "}");
                        }
                        for (JndiLookupFact lookup : javaFacts.lookups()) {
                            totals.lookups++;
                            lookups.add(lookup);
                            facts.add("{\"kind\":\"JNDI_LOOKUP\"," + toJson(lookup) + "}");
                        }
                    }
                } catch (Exception exception) {
                    totals.parseFailures++;
                    facts.add("{\"kind\":\"EJB_PARSE_FAILURE\",\"sourceFile\":\""
                            + escape(relative) + "\",\"error\":\""
                            + escape(exception.getClass().getSimpleName() + ": " + exception.getMessage())
                            + "\"}");
                }
                current.put(relative, sha256);
                writeCheckpoint(checkpoint, current);
            }
        }

        for (JndiLookupFact lookup : lookups) {
            boolean resolved = bindingsByName.containsKey(lookup.jndiName())
                    || beansByName.values().stream().anyMatch(bean ->
                    bean.jndiNames().contains(lookup.jndiName())
                            || bean.ejbName().equals(lookup.jndiName())
                            || lookup.jndiName().endsWith("/" + bean.ejbName()));
            if (resolved) totals.resolvedLookups++;
            else totals.unresolvedLookups++;
        }

        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String line : facts) {
                writer.write(line);
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, current);
        return new EjbDiscoverySummary(totals.descriptorFiles, totals.bindingFiles, totals.javaFiles,
                totals.beans, totals.bindings, totals.lookups, totals.resolvedLookups,
                totals.unresolvedLookups, totals.unchanged, totals.parseFailures);
    }

    private List<EjbBeanFact> parseEjbJar(Document document, String sourceFile) {
        List<EjbBeanFact> beans = new ArrayList<>();
        for (Element element : elements(document,
                "session", "entity", "message-driven")) {
            String ejbName = childText(element, "ejb-name");
            if (ejbName.isBlank()) continue;
            String kind = localName(element);
            String implementation = childText(element, "ejb-class");
            String home = childText(element, "home");
            String remote = childText(element, "remote");
            String localHome = childText(element, "local-home");
            String local = childText(element, "local");
            String ejbLink = childText(element, "ejb-link");
            List<String> interfaces = new ArrayList<>();
            if (!home.isBlank()) interfaces.add(home);
            if (!remote.isBlank()) interfaces.add(remote);
            if (!localHome.isBlank()) interfaces.add(localHome);
            if (!local.isBlank()) interfaces.add(local);
            beans.add(new EjbBeanFact(sourceFile, ejbName, "EJB2", kind,
                    implementation, home, remote, localHome, local, ejbLink,
                    interfaces, inferJndiNames(ejbName, remote, local)));
        }
        return beans;
    }

    private List<JndiBindingFact> parseVendorBindings(Document document, String sourceFile) {
        List<JndiBindingFact> bindings = new ArrayList<>();
        Map<String, Element> candidates = new LinkedHashMap<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (!(node instanceof Element element)) continue;
            candidates.put(localName(element) + "#" + index, element);
        }
        for (Element element : candidates.values()) {
            Map<String, String> attributes = attributes(element);
            String ejbName = firstAttribute(attributes,
                    "ejbName", "ejbname", "name", "ejb-name");
            String jndiName = firstAttribute(attributes,
                    "jndiName", "jndiname", "bindingName", "bindingname",
                    "jndi-name", "binding", "jndi");
            String interfaceName = firstAttribute(attributes,
                    "homeInterface", "remoteInterface", "localInterface",
                    "interface", "interfaceName");
            if (jndiName.isBlank() && (ejbName.isBlank()
                    || (!element.getTextContent().contains("ejb")
                    && !element.getTextContent().contains("JNDI")))) {
                continue;
            }
            if (jndiName.isBlank()) jndiName = ejbName;
            String earName = firstAttribute(attributes, "earName", "moduleName", "applicationName");
            bindings.add(new JndiBindingFact(sourceFile, ejbName, interfaceName,
                    jndiName, earName, true));
        }
        return bindings;
    }

    private JavaEjbFacts parseJava(Path path, String relative) throws IOException {
        List<EjbBeanFact> beans = new ArrayList<>();
        List<JndiLookupFact> lookups = new ArrayList<>();
        CompilationUnit unit = StaticJavaParser.parse(path);
        for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            List<String> annotationNames = type.getAnnotations().stream()
                    .map(annotation -> simpleName(annotation.getNameAsString())).toList();
            String ejbName = type.getNameAsString();
            String beanKind = null;
            if (annotationNames.contains("Stateless")) beanKind = "STATELESS";
            if (annotationNames.contains("Stateful")) beanKind = "STATEFUL";
            if (annotationNames.contains("Singleton")) beanKind = "SINGLETON";
            if (annotationNames.contains("MessageDriven")) beanKind = "MESSAGE_DRIVEN";
            if (beanKind != null) {
                List<String> interfaces = new ArrayList<>();
                type.getImplementedTypes().forEach(item -> interfaces.add(item.asString()));
                String remote = annotationValue(type, "Remote");
                String local = annotationValue(type, "Local");
                beans.add(new EjbBeanFact(relative, ejbName, "EJB3", beanKind,
                        type.getFullyQualifiedName().orElse(ejbName),
                        "", remote, "", local, "", interfaces,
                        inferJndiNames(ejbName, remote, local)));
            }
        }

        for (FieldDeclaration field : unit.findAll(FieldDeclaration.class)) {
            for (AnnotationExpr annotation : field.getAnnotations()) {
                if ("EJB".equals(simpleName(annotation.getNameAsString()))) {
                    String name = annotationValue(annotation);
                    if (!name.isBlank()) {
                        lookups.add(new JndiLookupFact(relative,
                                containingType(field), field.getBegin()
                                .map(position -> position.line).orElse(0),
                                name, "@" + annotation));
                    }
                }
            }
        }

        for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            if ("lookup".equals(call.getNameAsString()) && call.getArguments().size() == 1
                    && call.getArgument(0).isStringLiteralExpr()) {
                String jndiName = call.getArgument(0).asStringLiteralExpr().getValue();
                lookups.add(new JndiLookupFact(relative,
                        containingType(call),
                        call.getBegin().map(position -> position.line).orElse(0),
                        jndiName,
                        call.toString()));
            }
        }
        return new JavaEjbFacts(beans, lookups);
    }

    private static String containingType(Object node) {
        if (node instanceof FieldDeclaration field
                && field.findAncestor(ClassOrInterfaceDeclaration.class).isPresent()) {
            return field.findAncestor(ClassOrInterfaceDeclaration.class).get()
                    .getFullyQualifiedName()
                    .orElse(field.findAncestor(ClassOrInterfaceDeclaration.class).get().getNameAsString());
        }
        if (node instanceof MethodCallExpr call
                && call.findAncestor(ClassOrInterfaceDeclaration.class).isPresent()) {
            return call.findAncestor(ClassOrInterfaceDeclaration.class).get()
                    .getFullyQualifiedName()
                    .orElse(call.findAncestor(ClassOrInterfaceDeclaration.class).get().getNameAsString());
        }
        return "";
    }

    private static String annotationValue(ClassOrInterfaceDeclaration type, String annotationName) {
        for (AnnotationExpr annotation : type.getAnnotations()) {
            if (annotationName.equals(simpleName(annotation.getNameAsString()))) {
                return annotationValue(annotation);
            }
        }
        return "";
    }

    private static String simpleName(String qualifiedName) {
        int separator = qualifiedName.lastIndexOf('.');
        return separator >= 0 ? qualifiedName.substring(separator + 1) : qualifiedName;
    }

    private static String annotationValue(AnnotationExpr annotation) {
        if (annotation.isNormalAnnotationExpr()) {
            for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
                if ("name".equals(pair.getNameAsString()) && pair.getValue().isStringLiteralExpr()) {
                    return pair.getValue().asStringLiteralExpr().getValue();
                }
                if ("mappedName".equals(pair.getNameAsString()) && pair.getValue().isStringLiteralExpr()) {
                    return pair.getValue().asStringLiteralExpr().getValue();
                }
            }
        }
        if (annotation.isSingleMemberAnnotationExpr()) {
            var value = annotation.asSingleMemberAnnotationExpr().getMemberValue();
            if (value.isStringLiteralExpr()) return value.asStringLiteralExpr().getValue();
        }
        return "";
    }

    private static List<String> inferJndiNames(String ejbName, String remote, String local) {
        List<String> names = new ArrayList<>();
        if (!ejbName.isBlank()) names.add(ejbName);
        if (!remote.isBlank()) names.add(remote);
        if (!local.isBlank()) names.add(local);
        return names;
    }

    private Document parseXml(Path path) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setExpandEntityReferences(false);
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        return factory.newDocumentBuilder().parse(path.toFile());
    }

    private List<Element> elements(Document document, String... localNames) {
        List<String> names = List.of(localNames);
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element && names.contains(localName(element))) {
                result.add(element);
            }
        }
        return result;
    }

    private String childText(Element parent, String localName) {
        NodeList nodes = parent.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element && localName.equals(localName(element))) {
                return element.getTextContent().trim();
            }
        }
        return "";
    }

    private static String localName(Element element) {
        String localName = element.getLocalName();
        return localName == null ? element.getNodeName() : localName;
    }

    private static Map<String, String> attributes(Element element) {
        Map<String, String> attributes = new LinkedHashMap<>();
        var attributeNodes = element.getAttributes();
        for (int index = 0; index < attributeNodes.getLength(); index++) {
            var attribute = attributeNodes.item(index);
            attributes.put(attribute.getNodeName(), attribute.getNodeValue());
        }
        return attributes;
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

    private static boolean isXml(Path path) {
        String name = lowerName(path);
        return name.endsWith(".xml") || name.endsWith(".xmi");
    }

    private static boolean isJava(Path path) {
        return lowerName(path).endsWith(".java");
    }

    private static String lowerName(Path path) {
        return path.getFileName().toString().toLowerCase(Locale.ROOT);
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

    private static String relative(Path root, Path path) {
        return root.relativize(path).toString().replace('\\', '/');
    }

    private Map<String, String> readCheckpoint(Path checkpoint) throws IOException {
        Map<String, String> values = new LinkedHashMap<>();
        if (!Files.exists(checkpoint)) return values;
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
                    // Stream in bounded chunks.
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

    private static String toJson(EjbBeanFact bean) {
        return "\"sourceFile\":\"" + escape(bean.sourceFile())
                + "\",\"ejbName\":\"" + escape(bean.ejbName())
                + "\",\"ejbVersion\":\"" + escape(bean.ejbVersion())
                + "\",\"beanKind\":\"" + escape(bean.beanKind())
                + "\",\"implementation\":\"" + escape(bean.implementation())
                + "\",\"home\":\"" + escape(bean.home())
                + "\",\"remote\":\"" + escape(bean.remote())
                + "\",\"localHome\":\"" + escape(bean.localHome())
                + "\",\"local\":\"" + escape(bean.local())
                + "\",\"ejbLink\":\"" + escape(bean.ejbLink())
                + "\",\"interfaces\":" + toStringArray(bean.interfaces())
                + ",\"jndiNames\":" + toStringArray(bean.jndiNames()) + "}";
    }

    private static String toJson(JndiBindingFact binding) {
        return "\"sourceFile\":\"" + escape(binding.sourceFile())
                + "\",\"ejbName\":\"" + escape(binding.ejbName())
                + "\",\"interfaceName\":\"" + escape(binding.interfaceName())
                + "\",\"jndiName\":\"" + escape(binding.jndiName())
                + "\",\"earName\":\"" + escape(binding.earName())
                + "\",\"resolved\":" + binding.resolved() + "}";
    }

    private static String toJson(JndiLookupFact lookup) {
        return "\"sourceFile\":\"" + escape(lookup.sourceFile())
                + "\",\"declaringType\":\"" + escape(lookup.declaringType())
                + "\",\"line\":" + lookup.line()
                + ",\"jndiName\":\"" + escape(lookup.jndiName())
                + "\",\"lookupExpression\":\"" + escape(lookup.lookupExpression()) + "\"}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(EjbJndiDiscoveryService::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        StringBuilder escaped = new StringBuilder();
        for (char character : value.toCharArray()) {
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> escaped.append(character);
            }
        }
        return escaped.toString();
    }

    private record JavaEjbFacts(List<EjbBeanFact> beans, List<JndiLookupFact> lookups) {
    }

    private static final class Totals {
        long descriptorFiles;
        long bindingFiles;
        long javaFiles;
        long beans;
        long bindings;
        long lookups;
        long resolvedLookups;
        long unresolvedLookups;
        long unchanged;
        long parseFailures;
    }
}
