package com.enterprise.discovery.parser.java.spring;

import com.enterprise.discovery.common.checkpoint.Sha256;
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

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public final class SpringXmlAndAnnotationParser {
    private static final int BATCH_SIZE = 500;

    public SpringDiscoverySummary parseBatch(List<Path> sources, Path sourceRoot,
                                             Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        long xmlFiles = 0;
        long javaFiles = 0;
        long beans = 0;
        long wires = 0;
        long unresolvedWires = 0;
        long transactions = 0;
        long aopFacts = 0;
        long parseFailures = 0;

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (int start = 0; start < sources.size(); start += BATCH_SIZE) {
                int end = Math.min(start + BATCH_SIZE, sources.size());
                List<Path> batch = new ArrayList<>(sources.subList(start, end));
                for (Path source : batch) {
                    String relative = sourceRoot.relativize(source).toString().replace('\\', '/');
                    String sha256 = Sha256.hash(source);
                    try {
                        if (source.getFileName().toString().toLowerCase().endsWith(".xml")) {
                            Document document = parseXml(source);
                            if (!looksLikeSpring(document, source)) continue;
                            xmlFiles++;
                            List<SpringBeanArtifact> beanArtifacts = parseXmlBeans(document, relative, sha256);
                            for (SpringBeanArtifact bean : beanArtifacts) {
                                beans++;
                                writer.write("{\"kind\":\"SPRING_BEAN\"," + toJson(bean) + "}");
                                writer.newLine();
                                wires += bean.refNames().size();
                            }
                            for (SpringTransactionArtifact transaction :
                                    parseXmlTransactions(document, relative, sha256)) {
                                transactions++;
                                writer.write("{\"kind\":\"SPRING_TRANSACTION\"," + toJson(transaction) + "}");
                                writer.newLine();
                            }
                        } else if (source.getFileName().toString().toLowerCase().endsWith(".java")) {
                            javaFiles++;
                            JavaSpringFacts facts = parseJava(source, relative, sha256);
                            for (SpringBeanArtifact bean : facts.beans()) {
                                beans++;
                                writer.write("{\"kind\":\"SPRING_BEAN\"," + toJson(bean) + "}");
                                writer.newLine();
                            }
                            for (SpringTransactionArtifact transaction : facts.transactions()) {
                                transactions++;
                                writer.write("{\"kind\":\"SPRING_TRANSACTION\"," + toJson(transaction) + "}");
                                writer.newLine();
                            }
                            aopFacts += facts.aopCount();
                        }
                    } catch (Exception exception) {
                        parseFailures++;
                        writer.write("{\"kind\":\"SPRING_PARSE_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                        writer.newLine();
                    }
                }
                batch.clear();
                System.gc();
            }
        }
        return new SpringDiscoverySummary(xmlFiles, javaFiles, beans, unresolvedWires,
                transactions, aopFacts, parseFailures);
    }

    private List<SpringBeanArtifact> parseXmlBeans(Document document, String sourceFile,
                                                   String sha256) {
        List<SpringBeanArtifact> beans = new ArrayList<>();
        for (Element bean : elements(document, "bean")) {
            String name = firstAttribute(bean, "id", "name");
            if (name.isBlank()) continue;
            List<String> refs = new ArrayList<>();
            for (Element ref : descendants(bean, "ref")) {
                String refName = firstAttribute(ref, "bean", "local");
                if (!refName.isBlank()) refs.add(refName);
            }
            beans.add(new SpringBeanArtifact(sourceFile, name,
                    attribute(bean, "class"), attribute(bean, "scope"),
                    refs, false, sha256));
        }
        return beans;
    }

    private List<SpringTransactionArtifact> parseXmlTransactions(Document document,
                                                                  String sourceFile,
                                                                  String sha256) {
        List<SpringTransactionArtifact> transactions = new ArrayList<>();
        for (Element advice : elements(document, "advice")) {
            List<String> pointcuts = new ArrayList<>();
            for (Element method : descendants(advice, "method")) {
                String name = attribute(method, "name");
                if (!name.isBlank()) pointcuts.add(name);
            }
            transactions.add(new SpringTransactionArtifact(
                    sourceFile, attribute(advice, "transaction-manager"),
                    "*", "", "", "", pointcuts, sha256));
        }
        return transactions;
    }

    private JavaSpringFacts parseJava(Path source, String sourceFile,
                                      String sha256) throws IOException {
        List<SpringBeanArtifact> beans = new ArrayList<>();
        List<SpringTransactionArtifact> transactions = new ArrayList<>();
        long aopFacts = 0;
        CompilationUnit unit = StaticJavaParser.parse(source);
        for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            for (AnnotationExpr annotation : type.getAnnotations()) {
                String name = simpleName(annotation.getNameAsString());
                if (List.of("Component", "Service", "Repository", "Controller",
                        "RestController", "Configuration").contains(name)) {
                    beans.add(new SpringBeanArtifact(sourceFile,
                            type.getNameAsString(),
                            type.getFullyQualifiedName().orElse(type.getNameAsString()),
                            "", List.of(), false, sha256));
                }
            }
            for (MethodDeclaration method : type.getMethods()) {
                for (AnnotationExpr annotation : method.getAnnotations()) {
                    String name = simpleName(annotation.getNameAsString());
                    if ("Transactional".equals(name)) {
                        transactions.add(new SpringTransactionArtifact(
                                sourceFile,
                                type.getFullyQualifiedName().orElse(type.getNameAsString()),
                                method.getNameAsString(),
                                annotationPair(annotation, "propagation"),
                                annotationPair(annotation, "isolation"),
                                annotationPair(annotation, "rollbackFor"),
                                List.of(),
                                sha256));
                    }
                    if (List.of("Before", "After", "AfterReturning",
                            "AfterThrowing", "Around", "Pointcut").contains(name)) {
                        aopFacts++;
                    }
                }
            }
        }
        return new JavaSpringFacts(beans, transactions, aopFacts);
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

    private static boolean looksLikeSpring(Document document, Path path) {
        String root = document.getDocumentElement().getNodeName().toLowerCase(Locale.ROOT);
        if (root.contains("beans")) return true;
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.contains("spring") || name.contains("context");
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

    private static String firstAttribute(Element element, String... names) {
        for (String name : names) {
            String value = attribute(element, name);
            if (!value.isBlank()) return value;
        }
        return "";
    }

    private static String annotationPair(AnnotationExpr annotation, String pairName) {
        if (!annotation.isNormalAnnotationExpr()) return "";
        for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
            if (pairName.equals(pair.getNameAsString())) return pair.getValue().toString();
        }
        return "";
    }

    private static String simpleName(String qualified) {
        int separator = qualified.lastIndexOf('.');
        return separator >= 0 ? qualified.substring(separator + 1) : qualified;
    }

    private static String toJson(SpringBeanArtifact bean) {
        return "\"sourceFile\":\"" + escape(bean.sourceFile())
                + "\",\"beanName\":\"" + escape(bean.beanName())
                + "\",\"beanClass\":\"" + escape(bean.beanClass())
                + "\",\"scope\":\"" + escape(bean.scope())
                + "\",\"refNames\":" + toJsonArray(bean.refNames())
                + ",\"transactional\":" + bean.transactional()
                + ",\"sha256\":\"" + escape(bean.sha256()) + "\"}";
    }

    private static String toJson(SpringTransactionArtifact transaction) {
        return "\"sourceFile\":\"" + escape(transaction.sourceFile())
                + "\",\"declaringType\":\"" + escape(transaction.declaringType())
                + "\",\"methodName\":\"" + escape(transaction.methodName())
                + "\",\"propagation\":\"" + escape(transaction.propagation())
                + "\",\"isolation\":\"" + escape(transaction.isolation())
                + "\",\"rollbackFor\":\"" + escape(transaction.rollbackFor())
                + ",\"aopPointcuts\":" + toJsonArray(transaction.aopPointcuts())
                + ",\"sha256\":\"" + escape(transaction.sha256()) + "\"}";
    }

    private static String toJsonArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(SpringXmlAndAnnotationParser::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private record JavaSpringFacts(List<SpringBeanArtifact> beans,
                                   List<SpringTransactionArtifact> transactions,
                                   long aopCount) {
    }
}
