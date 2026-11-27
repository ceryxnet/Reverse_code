package com.enterprise.legacy.pipeline.spring;

import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.MethodDeclaration;
import com.github.javaparser.ast.expr.AnnotationExpr;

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

public final class SpringDiscoveryService {
    private static final String CHECKPOINT_SUFFIX = ".spring-checkpoint.tsv";
    private static final String JSONL_SUFFIX = ".spring-facts.jsonl";

    public SpringDiscoverySummary discover(Path sourceRoot, Path outputDirectory) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) {
            throw new IllegalArgumentException("Source root is not a directory: " + root);
        }
        Files.createDirectories(outputDirectory);
        Path checkpoint = outputDirectory.resolve(root.getFileName() + CHECKPOINT_SUFFIX);
        Path jsonl = outputDirectory.resolve(root.getFileName() + JSONL_SUFFIX);
        Map<String, String> prior = readCheckpoint(checkpoint);
        Map<String, String> current = new LinkedHashMap<>();
        Map<String, SpringBeanFact> beans = new LinkedHashMap<>();
        List<String> facts = new ArrayList<>();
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
                        if (!looksLikeSpring(document, path)) continue;
                        totals.xmlFiles++;

                        for (SpringBeanFact bean : parseXmlBeans(document, relative)) {
                            totals.beans++;
                            beans.put(bean.id(), bean);
                            facts.add("{\"kind\":\"SPRING_BEAN\"," + toJson(bean) + "}");
                        }
                        for (SpringAopFact aop : parseAop(document, relative)) {
                            totals.aopFacts++;
                            facts.add("{\"kind\":\"SPRING_AOP\"," + toJson(aop) + "}");
                        }
                        for (SpringTransactionFact transaction : parseTransactions(document, relative)) {
                            totals.transactions++;
                            facts.add("{\"kind\":\"SPRING_TRANSACTION\"," + toJson(transaction) + "}");
                        }
                    } else {
                        totals.javaFiles++;
                        for (SpringBeanFact bean : parseJavaBeans(path, relative)) {
                            totals.beans++;
                            beans.put(bean.id(), bean);
                            facts.add("{\"kind\":\"SPRING_BEAN\"," + toJson(bean) + "}");
                        }
                        for (SpringTransactionFact transaction : parseJavaTransactions(path, relative)) {
                            totals.transactions++;
                            facts.add("{\"kind\":\"SPRING_TRANSACTION\"," + toJson(transaction) + "}");
                        }
                        for (SpringAopFact aop : parseJavaAop(path, relative)) {
                            totals.aopFacts++;
                            facts.add("{\"kind\":\"SPRING_AOP\"," + toJson(aop) + "}");
                        }
                    }
                } catch (Exception exception) {
                    totals.parseFailures++;
                    facts.add("{\"kind\":\"SPRING_PARSE_FAILURE\",\"sourceFile\":\""
                            + escape(relative) + "\",\"error\":\""
                            + escape(exception.getClass().getSimpleName() + ": " + exception.getMessage())
                            + "\"}");
                }
                current.put(relative, sha256);
                writeCheckpoint(checkpoint, current);
            }
        }

        for (SpringBeanFact bean : beans.values()) {
            for (String ref : bean.refIds()) {
                if (!beans.containsKey(ref)) totals.unresolvedWires++;
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(jsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String fact : facts) {
                writer.write(fact);
                writer.newLine();
            }
        }
        writeCheckpoint(checkpoint, current);
        return new SpringDiscoverySummary(totals.xmlFiles, totals.javaFiles, totals.beans,
                totals.unresolvedWires, totals.transactions, totals.aopFacts,
                totals.unchanged, totals.parseFailures);
    }

    private List<SpringBeanFact> parseXmlBeans(Document document, String sourceFile) {
        List<SpringBeanFact> facts = new ArrayList<>();
        for (Element bean : elements(document, "bean")) {
            String id = firstAttribute(bean, "id", "name");
            if (id.isBlank()) continue;
            List<String> refs = new ArrayList<>();
            for (Element ref : descendants(bean, "ref")) {
                String value = firstAttribute(ref, "bean", "local");
                if (!value.isBlank()) refs.add(value);
            }
            facts.add(new SpringBeanFact(sourceFile, id,
                    attribute(bean, "name"),
                    attribute(bean, "class"),
                    attribute(bean, "scope"),
                    attribute(bean, "lazy-init"),
                    refs,
                    List.of()));
        }
        return facts;
    }

    private List<SpringTransactionFact> parseTransactions(Document document, String sourceFile) {
        List<SpringTransactionFact> facts = new ArrayList<>();
        for (Element advice : elements(document, "advice")) {
            String target = attribute(advice, "transaction-manager");
            List<String> methods = new ArrayList<>();
            for (Element attribute : descendants(advice, "attributes")) {
                for (Element method : descendants(attribute, "method")) {
                    String name = attribute(method, "name");
                    if (!name.isBlank()) methods.add(name);
                }
            }
            facts.add(new SpringTransactionFact(sourceFile, "TX_ADVICE", target,
                    "", "", "", methods));
        }
        for (Element attribute : elements(document, "attribute")) {
            List<String> methods = new ArrayList<>();
            for (Element method : descendants(attribute, "method")) {
                String name = attribute(method, "name");
                if (!name.isBlank()) methods.add(name);
            }
            facts.add(new SpringTransactionFact(sourceFile, "TX_ATTRIBUTE",
                    attribute(attribute, "transaction-manager"),
                    "", "", "", methods));
        }
        return facts;
    }

    private List<SpringAopFact> parseAop(Document document, String sourceFile) {
        List<SpringAopFact> facts = new ArrayList<>();
        for (Element advisor : elements(document, "advisor")) {
            facts.add(new SpringAopFact(sourceFile, "ADVISOR",
                    attribute(advisor, "id"),
                    attribute(advisor, "pointcut"),
                    attribute(advisor, "advice-ref"),
                    ""));
        }
        for (Element aspect : elements(document, "aspect")) {
            String aspectId = attribute(aspect, "id");
            for (Element pointcut : descendants(aspect, "pointcut")) {
                facts.add(new SpringAopFact(sourceFile, "POINTCUT", aspectId,
                        attribute(pointcut, "expression"),
                        attribute(aspect, "ref"),
                        attribute(pointcut, "id")));
            }
        }
        return facts;
    }

    private List<SpringBeanFact> parseJavaBeans(Path path, String sourceFile) throws IOException {
        List<SpringBeanFact> facts = new ArrayList<>();
        CompilationUnit unit = StaticJavaParser.parse(path);
        for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            for (AnnotationExpr annotation : type.getAnnotations()) {
                String name = simpleName(annotation.getNameAsString());
                if (List.of("Component", "Service", "Repository", "Controller",
                        "RestController", "Configuration").contains(name)) {
                    facts.add(new SpringBeanFact(sourceFile,
                            type.getNameAsString(),
                            "",
                            type.getFullyQualifiedName().orElse(type.getNameAsString()),
                            "",
                            "",
                            List.of(),
                            List.of(name)));
                }
            }
            for (var method : type.findAll(com.github.javaparser.ast.body.MethodDeclaration.class)) {
                for (AnnotationExpr annotation : method.getAnnotations()) {
                    if ("Bean".equals(simpleName(annotation.getNameAsString()))) {
                        facts.add(new SpringBeanFact(sourceFile,
                                method.getNameAsString(),
                                "",
                                method.getTypeAsString(),
                                "",
                                "",
                                List.of(),
                                List.of("Bean")));
                    }
                }
            }
        }
        return facts;
    }

    private List<SpringTransactionFact> parseJavaTransactions(Path path, String sourceFile) throws IOException {
        List<SpringTransactionFact> facts = new ArrayList<>();
        CompilationUnit unit = StaticJavaParser.parse(path);
        for (MethodDeclaration method : unit.findAll(MethodDeclaration.class)) {
            for (AnnotationExpr annotation : method.getAnnotations()) {
                if ("Transactional".equals(simpleName(annotation.getNameAsString()))) {
                    facts.add(new SpringTransactionFact(sourceFile, "ANNOTATION",
                            containingType(method),
                            annotationPair(annotation, "propagation"),
                            annotationPair(annotation, "isolation"),
                            annotationPair(annotation, "rollbackFor"),
                            List.of(method.getNameAsString())));
                }
            }
        }
        return facts;
    }

    private List<SpringAopFact> parseJavaAop(Path path, String sourceFile) throws IOException {
        List<SpringAopFact> facts = new ArrayList<>();
        CompilationUnit unit = StaticJavaParser.parse(path);
        for (MethodDeclaration method : unit.findAll(MethodDeclaration.class)) {
            for (AnnotationExpr annotation : method.getAnnotations()) {
                String name = simpleName(annotation.getNameAsString());
                if (List.of("Before", "After", "AfterReturning",
                        "AfterThrowing", "Around", "Pointcut").contains(name)) {
                    String expression = annotationSingleValue(annotation);
                    facts.add(new SpringAopFact(sourceFile, name,
                            containingType(method),
                            expression,
                            "",
                            method.getNameAsString()));
                }
            }
        }
        return facts;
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

    private boolean looksLikeSpring(Document document, Path path) {
        String rootName = document.getDocumentElement().getNodeName().toLowerCase(Locale.ROOT);
        if (rootName.contains("beans")) return true;
        String text = document.getDocumentElement().getTextContent();
        return text.contains("org.springframework")
                || lowerName(path).contains("spring")
                || lowerName(path).contains("context");
    }

    private List<Element> elements(Document document, String localName) {
        List<Element> result = new ArrayList<>();
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element && localName.equals(localName(element))) {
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
            if (node instanceof Element element && localName.equals(localName(element))) {
                result.add(element);
            }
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

    private static String firstAttribute(Element element, String... names) {
        for (String name : names) {
            String value = attribute(element, name);
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private static String containingType(MethodDeclaration method) {
        return method.findAncestor(ClassOrInterfaceDeclaration.class)
                .flatMap(type -> type.getFullyQualifiedName())
                .orElse(method.findAncestor(ClassOrInterfaceDeclaration.class)
                        .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""));
    }

    private static String simpleName(String value) {
        int separator = value.lastIndexOf('.');
        return separator >= 0 ? value.substring(separator + 1) : value;
    }

    private static String annotationPair(AnnotationExpr annotation, String pairName) {
        if (!annotation.isNormalAnnotationExpr()) return "";
        for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
            if (pairName.equals(pair.getNameAsString())) return pair.getValue().toString();
        }
        return "";
    }

    private static String annotationSingleValue(AnnotationExpr annotation) {
        if (annotation.isNormalAnnotationExpr()) {
            for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
                if ("value".equals(pair.getNameAsString()) || "pointcut".equals(pair.getNameAsString())) {
                    return pair.getValue().toString();
                }
            }
        }
        if (annotation.isSingleMemberAnnotationExpr()) {
            return annotation.asSingleMemberAnnotationExpr().getMemberValue().toString();
        }
        return "";
    }

    private static boolean isXml(Path path) {
        return lowerName(path).endsWith(".xml") || lowerName(path).endsWith(".xmi");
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
                if (separator > 0) values.put(line.substring(0, separator),
                        line.substring(separator + 1));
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
        for (byte value : bytes) result.append(Character.forDigit((value >>> 4) & 0xf, 16))
                .append(Character.forDigit(value & 0xf, 16));
        return result.toString();
    }

    private static String toJson(SpringBeanFact bean) {
        return "\"sourceFile\":\"" + escape(bean.sourceFile())
                + "\",\"id\":\"" + escape(bean.id())
                + "\",\"name\":\"" + escape(bean.name())
                + "\",\"className\":\"" + escape(bean.className())
                + "\",\"scope\":\"" + escape(bean.scope())
                + "\",\"lazyInit\":\"" + escape(bean.lazyInit())
                + "\",\"refIds\":" + toStringArray(bean.refIds())
                + ",\"autowireCandidates\":" + toStringArray(bean.autowireCandidates()) + "}";
    }

    private static String toJson(SpringTransactionFact transaction) {
        return "\"sourceFile\":\"" + escape(transaction.sourceFile())
                + "\",\"kind\":\"" + escape(transaction.kind())
                + "\",\"target\":\"" + escape(transaction.target())
                + "\",\"propagation\":\"" + escape(transaction.propagation())
                + "\",\"isolation\":\"" + escape(transaction.isolation())
                + "\",\"rollbackFor\":\"" + escape(transaction.rollbackFor())
                + "\",\"methods\":" + toStringArray(transaction.methods()) + "}";
    }

    private static String toJson(SpringAopFact aop) {
        return "\"sourceFile\":\"" + escape(aop.sourceFile())
                + "\",\"kind\":\"" + escape(aop.kind())
                + "\",\"id\":\"" + escape(aop.id())
                + "\",\"expression\":\"" + escape(aop.expression())
                + "\",\"advice\":\"" + escape(aop.advice())
                + "\",\"method\":\"" + escape(aop.method()) + "\"}";
    }

    private static String toStringArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(SpringDiscoveryService::escape).toList()) + "\"]";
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

    private static final class Totals {
        long xmlFiles;
        long javaFiles;
        long beans;
        long unresolvedWires;
        long transactions;
        long aopFacts;
        long unchanged;
        long parseFailures;
    }
}
