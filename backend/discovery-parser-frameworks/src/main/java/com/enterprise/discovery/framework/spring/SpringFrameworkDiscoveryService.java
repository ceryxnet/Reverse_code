package com.enterprise.discovery.framework.spring;

import com.enterprise.discovery.common.checkpoint.Sha256;
import com.github.javaparser.StaticJavaParser;
import com.github.javaparser.ast.CompilationUnit;
import com.github.javaparser.ast.body.ClassOrInterfaceDeclaration;
import com.github.javaparser.ast.body.FieldDeclaration;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SpringFrameworkDiscoveryService {
    private static final int BATCH_SIZE = 500;

    public SpringDiscoverySummary discover(Path root, Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        Totals totals = new Totals();
        Map<String, String> interfaceImplementations = new LinkedHashMap<>();
        List<String> facts = new ArrayList<>();

        try (var paths = Files.walk(root)) {
            List<Path> files = paths.filter(Files::isRegularFile)
                    .filter(path -> !isExcluded(root, path))
                    .filter(path -> {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        return name.endsWith(".xml") || name.endsWith(".java");
                    })
                    .limit(500000)
                    .toList();
            for (int start = 0; start < files.size(); start += BATCH_SIZE) {
                List<Path> batch = new ArrayList<>(files.subList(start,
                        Math.min(start + BATCH_SIZE, files.size())));
                for (Path path : batch) {
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    String sha = Sha256.hash(path);
                    try {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        if (name.endsWith(".xml")) {
                            Document document = parseXml(path);
                            if (!looksLikeSpring(document, path)) continue;
                            totals.xmlFiles++;
                            parseXmlBeans(document, relative, sha, interfaceImplementations,
                                    facts, totals);
                            parseXmlTransactions(document, relative, sha, facts, totals);
                            parseXmlEjbProxies(document, relative, sha, facts, totals);
                        } else {
                            totals.javaFiles++;
                            parseJavaAnnotations(path, relative, sha,
                                    interfaceImplementations, facts, totals);
                        }
                    } catch (Exception exception) {
                        totals.parseFailures++;
                        facts.add("{\"kind\":\"SPRING_PARSE_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                    }
                }
                batch.clear();
                System.gc();
            }
        }

        try (BufferedWriter writer = Files.newBufferedWriter(outputJsonl,
                StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String fact : facts) writer.write(fact + "\n");
        }
        return new SpringDiscoverySummary(totals.xmlFiles, totals.javaFiles,
                totals.beans, totals.wiringEdges, totals.unresolvedWires,
                totals.transactions, totals.aopRules, totals.ejbProxyBeans,
                totals.parseFailures);
    }

    private void parseXmlBeans(Document document, String sourceFile, String sha,
                               Map<String, String> implementations,
                               List<String> facts, Totals totals) {
        for (Element bean : elements(document, "bean")) {
            String name = firstAttribute(bean, "id", "name");
            if (name.isBlank()) continue;
            String className = attribute(bean, "class");
            String scope = attribute(bean, "scope");
            totals.beans++;
            if (!className.isBlank()) implementations.put(name, className);
            List<String> refs = new ArrayList<>();
            for (Element property : descendants(bean, "property")) {
                for (Element ref : descendants(property, "ref")) {
                    String refName = firstAttribute(ref, "bean", "local");
                    if (!refName.isBlank()) refs.add(refName);
                }
                String interfaceType = attribute(property, "ref");
                String implementation = interfaceType.isBlank()
                        ? "" : implementations.getOrDefault(interfaceType, "");
                facts.add("{\"kind\":\"SPRING_WIRING_EDGE\",\"sourceBean\":\""
                        + escape(name) + "\",\"targetBean\":\""
                        + escape(interfaceType) + "\",\"injectionKind\":\"PROPERTY\"," 
                        + "\"interfaceType\":\"" + escape(interfaceType)
                        + "\",\"implementationType\":\"" + escape(implementation)
                        + "\",\"sourceFile\":\"" + escape(sourceFile)
                        + "\",\"sha256\":\"" + sha + "\"}");
                totals.wiringEdges++;
                if (!interfaceType.isBlank() && implementation.isBlank()) {
                    totals.unresolvedWires++;
                }
            }
            for (Element constructorArg : descendants(bean, "constructor-arg")) {
                for (Element ref : descendants(constructorArg, "ref")) {
                    String refName = firstAttribute(ref, "bean", "local");
                    if (refName.isBlank()) continue;
                    refs.add(refName);
                    String implementation = implementations.getOrDefault(refName, "");
                    facts.add("{\"kind\":\"SPRING_WIRING_EDGE\",\"sourceBean\":\""
                            + escape(name) + "\",\"targetBean\":\"" + escape(refName)
                            + "\",\"injectionKind\":\"CONSTRUCTOR\","
                            + "\"implementationType\":\"" + escape(implementation)
                            + "\",\"sourceFile\":\"" + escape(sourceFile)
                            + "\",\"sha256\":\"" + sha + "\"}");
                    totals.wiringEdges++;
                    if (implementation.isBlank()) totals.unresolvedWires++;
                }
            }
            facts.add("{\"kind\":\"SPRING_BEAN\",\"sourceFile\":\""
                    + escape(sourceFile) + "\",\"beanName\":\"" + escape(name)
                    + "\",\"beanClass\":\"" + escape(className)
                    + "\",\"scope\":\"" + escape(scope)
                    + "\",\"refNames\":" + toJsonArray(refs)
                    + ",\"sha256\":\"" + sha + "\"}");
        }
    }

    private void parseXmlTransactions(Document document, String sourceFile, String sha,
                                      List<String> facts, Totals totals) {
        for (Element advice : elements(document, "advice")) {
            List<String> methods = new ArrayList<>();
            for (Element method : descendants(advice, "method")) {
                String name = attribute(method, "name");
                if (!name.isBlank()) methods.add(name);
            }
            totals.transactions++;
            totals.aopRules++;
            facts.add("{\"kind\":\"SPRING_TRANSACTION\",\"sourceFile\":\""
                    + escape(sourceFile) + "\",\"kind\":\"TX_ADVICE"
                    + "\",\"transactionManager\":\""
                    + escape(attribute(advice, "transaction-manager"))
                    + "\",\"methods\":" + toJsonArray(methods)
                    + ",\"sha256\":\"" + sha + "\"}");
        }
        for (Element advisor : elements(document, "advisor")) {
            totals.aopRules++;
            facts.add("{\"kind\":\"SPRING_AOP\",\"sourceFile\":\""
                    + escape(sourceFile) + "\",\"kind\":\"ADVISOR"
                    + "\",\"pointcut\":\"" + escape(attribute(advisor, "pointcut"))
                    + "\",\"adviceRef\":\"" + escape(attribute(advisor, "advice-ref"))
                    + "\",\"sha256\":\"" + sha + "\"}");
        }
    }

    private void parseXmlEjbProxies(Document document, String sourceFile, String sha,
                                    List<String> facts, Totals totals) {
        for (Element bean : elements(document, "bean")) {
            String className = attribute(bean, "class");
            if (className.contains("StatelessSessionProxyFactoryBean")
                    || className.contains("jndi") || localName(bean).equals("jndi-lookup")) {
                totals.ejbProxyBeans++;
                String jndiName = firstAttribute(bean, "jndiName", "jndi-name");
                facts.add("{\"kind\":\"SPRING_EJB_PROXY\",\"sourceFile\":\""
                        + escape(sourceFile) + "\",\"beanClass\":\"" + escape(className)
                        + "\",\"jndiName\":\"" + escape(jndiName)
                        + "\",\"sha256\":\"" + sha + "\"}");
            }
        }
        for (Element lookup : elements(document, "jndi-lookup")) {
            totals.ejbProxyBeans++;
            facts.add("{\"kind\":\"SPRING_EJB_PROXY\",\"sourceFile\":\""
                    + escape(sourceFile) + "\",\"jndiName\":\""
                    + escape(attribute(lookup, "jndi-name"))
                    + "\",\"sha256\":\"" + sha + "\"}");
        }
    }

    private void parseJavaAnnotations(Path source, String sourceFile, String sha,
                                      Map<String, String> implementations,
                                      List<String> facts, Totals totals) throws IOException {
        CompilationUnit unit = StaticJavaParser.parse(source);
        for (ClassOrInterfaceDeclaration type : unit.findAll(ClassOrInterfaceDeclaration.class)) {
            for (AnnotationExpr annotation : type.getAnnotations()) {
                String name = simpleName(annotation.getNameAsString());
                if (List.of("Component", "Service", "Repository", "Controller",
                        "RestController", "Configuration").contains(name)) {
                    totals.beans++;
                    String typeName = type.getFullyQualifiedName().orElse(type.getNameAsString());
                    implementations.put(typeName, typeName);
                    facts.add("{\"kind\":\"SPRING_BEAN\",\"sourceFile\":\""
                            + escape(sourceFile) + "\",\"beanName\":\""
                            + escape(type.getNameAsString())
                            + "\",\"beanClass\":\"" + escape(typeName)
                            + "\",\"annotation\":\"" + escape(name)
                            + "\",\"sha256\":\"" + sha + "\"}");
                }
            }
            for (FieldDeclaration field : type.getFields()) {
                for (AnnotationExpr annotation : field.getAnnotations()) {
                    String annotationName = simpleName(annotation.getNameAsString());
                    if (List.of("Autowired", "Inject", "Resource").contains(annotationName)) {
                        totals.wiringEdges++;
                        String targetType = field.getElementType().asString();
                        String implementation = implementations.getOrDefault(targetType,
                                implementations.get(typeName(type)));
                        facts.add("{\"kind\":\"SPRING_WIRING_EDGE\",\"sourceBean\":\""
                                + escape(type.getNameAsString())
                                + "\",\"targetBean\":\"" + escape(targetType)
                                + "\",\"injectionKind\":\"" + escape(annotationName)
                                + "\",\"interfaceType\":\"" + escape(targetType)
                                + "\",\"implementationType\":\"" + escape(implementation)
                                + "\",\"sourceFile\":\"" + escape(sourceFile)
                                + "\",\"sha256\":\"" + sha + "\"}");
                        if (implementation == null) totals.unresolvedWires++;
                    }
                }
            }
            for (MethodDeclaration method : type.getMethods()) {
                for (AnnotationExpr annotation : method.getAnnotations()) {
                    String annotationName = simpleName(annotation.getNameAsString());
                    if ("Transactional".equals(annotationName)) {
                        totals.transactions++;
                        facts.add("{\"kind\":\"SPRING_TRANSACTION\",\"sourceFile\":\""
                                + escape(sourceFile) + "\",\"declaringType\":\""
                                + escape(type.getFullyQualifiedName().orElse(type.getNameAsString()))
                                + "\",\"methodName\":\"" + escape(method.getNameAsString())
                                + "\",\"propagation\":\"" + escape(annotationPair(annotation, "propagation"))
                                + "\",\"isolation\":\"" + escape(annotationPair(annotation, "isolation"))
                                + "\",\"readOnly\":\"" + escape(annotationPair(annotation, "readOnly"))
                                + "\",\"rollbackFor\":\"" + escape(annotationPair(annotation, "rollbackFor"))
                                + "\",\"sha256\":\"" + sha + "\"}");
                    }
                    if (List.of("Before", "After", "AfterReturning",
                            "AfterThrowing", "Around", "Pointcut").contains(annotationName)) {
                        totals.aopRules++;
                    }
                }
            }
        }
    }

    private static String typeName(ClassOrInterfaceDeclaration type) {
        return type.getFullyQualifiedName().orElse(type.getNameAsString());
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

    private static String toJsonArray(List<String> values) {
        return "[\"" + String.join("\",\"", values.stream()
                .map(SpringFrameworkDiscoveryService::escape).toList()) + "\"]";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private static final class Totals {
        long xmlFiles;
        long javaFiles;
        long beans;
        long wiringEdges;
        long unresolvedWires;
        long transactions;
        long aopRules;
        long ejbProxyBeans;
        long parseFailures;
    }
}
