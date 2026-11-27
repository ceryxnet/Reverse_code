package com.enterprise.discovery.framework.ejb;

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
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import org.xml.sax.InputSource;

public final class EjbCrossEarDiscoveryService {
    private static final int BATCH_SIZE = 500;

    public EjbDiscoverySummary discover(Path root, Path outputJsonl) throws IOException {
        Files.createDirectories(outputJsonl.toAbsolutePath().getParent());
        Map<String, EjbBinding> bindings = new LinkedHashMap<>();
        Map<String, String> constants = new LinkedHashMap<>();
        Totals totals = new Totals();
        List<String> facts = new ArrayList<>();

        try (var paths = Files.walk(root)) {
            List<Path> sourceFiles = paths.filter(Files::isRegularFile)
                    .filter(path -> !isExcluded(root, path))
                    .filter(path -> isDescriptorOrJavaOrProperties(path))
                    .limit(500000)
                    .toList();

            for (int start = 0; start < sourceFiles.size(); start += BATCH_SIZE) {
                List<Path> batch = new ArrayList<>(sourceFiles.subList(start,
                        Math.min(start + BATCH_SIZE, sourceFiles.size())));
                for (Path path : batch) {
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    String sha = Sha256.hash(path);
                    try {
                        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
                        if (name.endsWith(".java")) {
                            totals.javaFiles++;
                            JavaFacts javaFacts = parseJava(path, relative, sha);
                            constants.putAll(javaFacts.constants());
                            for (EjbBinding bean : javaFacts.beans()) {
                                totals.ejbBeans++;
                                bindings.put(bean.ejbName(), bean);
                                bindings.put(bean.jndiName(), bean);
                                facts.add(toBeanJson(bean));
                            }
                            for (JndiLookup lookup : javaFacts.lookups()) {
                                totals.jndiLookups++;
                                EjbBinding target = resolveBinding(
                                        lookup.jndiName(), constants, bindings);
                                JndiLookup resolved = new JndiLookup(
                                        lookup.sourceFile(), lookup.callerType(),
                                        lookup.methodName(), lookup.line(),
                                        lookup.expression(), lookup.jndiName(),
                                        target != null, target);
                                if (resolved.resolved()) totals.resolved++;
                                else totals.unresolved++;
                                facts.add(toLookupJson(resolved, sha));
                            }
                        } else if (name.endsWith(".properties")) {
                            Properties properties = new Properties();
                            try (var reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                                properties.load(reader);
                            }
                            for (String propertyName : properties.stringPropertyNames()) {
                                if (propertyName.toLowerCase(Locale.ROOT).contains("jndi")
                                        || propertyName.toLowerCase(Locale.ROOT).contains("ejb")) {
                                    constants.put(propertyName, properties.getProperty(propertyName));
                                }
                            }
                        } else if (isXmlOrXmi(path)) {
                            if (!isEjbRelatedXml(path)) continue;
                            Document document = parseXml(path);
                            String fileName = path.getFileName().toString().toLowerCase(Locale.ROOT);
                            if (fileName.equals("ejb-jar.xml")
                                    || documentName(document).contains("ejb-jar")) {
                                totals.descriptorFiles++;
                            }
                            if (fileName.contains("bnd") || fileName.contains("weblogic")
                                    || fileName.contains("jboss")) {
                                totals.bindingFiles++;
                            }
                            parseEjbDescriptor(document, relative, sha, bindings, facts, totals);
                            parseEjbRefs(document, relative, sha, constants, facts, totals);
                            parseVendorBindings(document, relative, sha, bindings,
                                    facts, totals);
                        }
                    } catch (Exception exception) {
                        totals.parseFailures++;
                        facts.add("{\"kind\":\"EJB_PARSE_FAILURE\",\"sourceFile\":\""
                                + escape(relative) + "\",\"error\":\""
                                + escape(exception.getMessage()) + "\"}");
                    }
                }
                batch.clear();
                System.gc();
            }
        }

        try (var writer = Files.newBufferedWriter(outputJsonl, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
            for (String fact : facts) writer.write(fact + "\n");
        }
        return new EjbDiscoverySummary(totals.descriptorFiles, totals.bindingFiles,
                totals.javaFiles, totals.ejbBeans, totals.ejbRefs,
                totals.jndiLookups, totals.resolved, totals.unresolved,
                totals.parseFailures);
    }

    private JavaFacts parseJava(Path path, String relative, String sha) throws IOException {
        CompilationUnit unit = StaticJavaParser.parse(path);
        Map<String, String> constants = new LinkedHashMap<>();
        List<EjbBinding> beans = new ArrayList<>();
        List<JndiLookup> lookups = new ArrayList<>();

        for (var field : unit.findAll(FieldDeclaration.class)) {
            boolean constant = field.isStatic() && field.isFinal();
            if (!constant) continue;
            field.getVariables().forEach(variable ->
                    variable.getInitializer().ifPresent(initializer -> {
                        if (initializer.isStringLiteralExpr()) {
                            constants.put(variable.getNameAsString(),
                                    initializer.asStringLiteralExpr().getValue());
                        }
                    }));
        }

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
                String name = type.getNameAsString();
                String implementation = type.getFullyQualifiedName().orElse(name);
                String jndi = annotationValue(type.getAnnotations(), "mappedName",
                        "lookup", "name");
                if (jndi.isBlank()) jndi = name;
                beans.add(new EjbBinding(relative, name, kind, implementation,
                        "", "", "", jndi, inferEar(relative)));
            }
        }

        for (MethodCallExpr call : unit.findAll(MethodCallExpr.class)) {
            if (!"lookup".equals(call.getNameAsString())
                    || call.getArguments().isEmpty()) continue;
            String expression = call.getArgument(0).toString();
            String jndiName = call.getArgument(0).isStringLiteralExpr()
                    ? call.getArgument(0).asStringLiteralExpr().getValue()
                    : constants.getOrDefault(expression, expression);
            lookups.add(new JndiLookup(relative,
                    containingType(call), containingMethod(call),
                    call.getBegin().map(position -> position.line).orElse(0),
                    call.toString(), jndiName, false, null));
        }
        return new JavaFacts(constants, beans, lookups);
    }

    private void parseEjbDescriptor(Document document, String sourceFile, String sha,
                                    Map<String, EjbBinding> bindings,
                                    List<String> facts, Totals totals) {
        for (Element element : elements(document, "session", "entity", "message-driven")) {
            String ejbName = childText(element, "ejb-name");
            if (ejbName.isBlank()) continue;
            String kind = localName(element).toUpperCase(Locale.ROOT);
            String implementation = childText(element, "ejb-class");
            String home = childText(element, "home");
            String remote = childText(element, "remote");
            String local = childText(element, "local");
            String jndiName = remote.isBlank() ? ejbName : remote;
            EjbBinding binding = new EjbBinding(sourceFile, ejbName, kind,
                    implementation, home, remote, local, jndiName,
                    inferEar(sourceFile));
            totals.ejbBeans++;
            bindings.put(ejbName, binding);
            bindings.put(jndiName, binding);
            facts.add(toBeanJson(binding));
        }
    }

    private void parseVendorBindings(Document document, String sourceFile, String sha,
                                     Map<String, EjbBinding> bindings,
                                     List<String> facts, Totals totals) {
        NodeList nodes = document.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (!(node instanceof Element element)) continue;
            Map<String, String> attributes = attributes(element);
            String ejbName = firstAttribute(attributes,
                    "ejbName", "ejbname", "name");
            String jndiName = firstAttribute(attributes,
                    "jndiName", "jndiname", "bindingName",
                    "jndi-name", "binding");
            if (ejbName.isBlank() && jndiName.isBlank()) continue;
            if (jndiName.isBlank()) jndiName = ejbName;
            EjbBinding existing = bindings.get(ejbName);
            EjbBinding binding = existing == null
                    ? new EjbBinding(sourceFile, ejbName, "BOUND_BEAN",
                    "", "", "", "", jndiName, inferEar(sourceFile))
                    : new EjbBinding(sourceFile, existing.ejbName(),
                    existing.kind(), existing.implementation(),
                    existing.home(), existing.remote(), existing.local(),
                    jndiName, existing.ear());
            bindings.put(ejbName, binding);
            bindings.put(jndiName, binding);
            facts.add(toBeanJson(binding));
        }
    }

    private void parseEjbRefs(Document document, String sourceFile, String sha,
                              Map<String, String> constants, List<String> facts,
                              Totals totals) {
        for (Element ref : elements(document, "ejb-ref", "ejb-local-ref")) {
            totals.ejbRefs++;
            String ejbRefName = childText(ref, "ejb-ref-name");
            String ejbRefType = childText(ref, "ejb-ref-type");
            String home = childText(ref, "home");
            String remote = childText(ref, "remote");
            String jndiName = childText(ref, "ejb-link");
            if (jndiName.isBlank()) jndiName = constants.getOrDefault(ejbRefName, ejbRefName);
            facts.add("{\"kind\":\"EJB_REF\",\"sourceFile\":\"" + escape(sourceFile)
                    + "\",\"refName\":\"" + escape(ejbRefName)
                    + "\",\"refType\":\"" + escape(ejbRefType)
                    + "\",\"home\":\"" + escape(home)
                    + "\",\"remote\":\"" + escape(remote)
                    + "\",\"jndiName\":\"" + escape(jndiName)
                    + "\",\"sha256\":\"" + sha + "\"}");
        }
    }

    private EjbBinding resolveBinding(String lookupName,
                                      Map<String, String> constants,
                                      Map<String, EjbBinding> bindings) {
        if (lookupName.isBlank()) return null;
        EjbBinding direct = bindings.get(lookupName);
        if (direct != null) return direct;
        String constant = constants.get(lookupName);
        if (constant != null) return bindings.get(constant);
        for (var entry : bindings.entrySet()) {
            if (lookupName.endsWith("/" + entry.getKey())
                    || lookupName.endsWith("." + entry.getKey())) {
                return entry.getValue();
            }
        }
        return null;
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

    private static boolean isDescriptorOrJavaOrProperties(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".java") || name.endsWith(".xml")
                || name.endsWith(".xmi") || name.endsWith(".properties");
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

    private static boolean isXmlOrXmi(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        return name.endsWith(".xml") || name.endsWith(".xmi");
    }

    private static boolean isExcluded(Path root, Path path) {
        for (Path segment : root.relativize(path)) {
            String name = segment.toString();
            if (name.equals(".git") || name.equals("target")
                    || name.equals("build") || name.equals("node_modules")) return true;
        }
        return false;
    }

    private static String documentName(Document document) {
        return document.getDocumentElement() == null
                ? "" : localName(document.getDocumentElement()).toLowerCase(Locale.ROOT);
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

    private static String childText(Element parent, String localName) {
        NodeList nodes = parent.getElementsByTagName("*");
        for (int index = 0; index < nodes.getLength(); index++) {
            Node node = nodes.item(index);
            if (node instanceof Element element
                    && localName.equals(localName(element))) {
                return element.getTextContent().trim();
            }
        }
        return "";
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
                        || entry.getKey().toLowerCase(Locale.ROOT)
                        .contains(name.toLowerCase(Locale.ROOT))) {
                    return entry.getValue();
                }
            }
        }
        return "";
    }

    private static String annotationValue(List<AnnotationExpr> annotations,
                                          String... names) {
        for (AnnotationExpr annotation : annotations) {
            for (String name : names) {
                if (!simpleName(annotation.getNameAsString()).equalsIgnoreCase(name)) continue;
                if (annotation.isNormalAnnotationExpr()) {
                    for (var pair : annotation.asNormalAnnotationExpr().getPairs()) {
                        if (List.of(names).contains(pair.getNameAsString())
                                && pair.getValue().isStringLiteralExpr()) {
                            return pair.getValue().asStringLiteralExpr().getValue();
                        }
                    }
                }
                if (annotation.isSingleMemberAnnotationExpr()
                        && annotation.asSingleMemberAnnotationExpr()
                        .getMemberValue().isStringLiteralExpr()) {
                    return annotation.asSingleMemberAnnotationExpr()
                            .getMemberValue().asStringLiteralExpr().getValue();
                }
            }
        }
        return "";
    }

    private static String containingType(MethodCallExpr call) {
        return call.findAncestor(ClassOrInterfaceDeclaration.class)
                .flatMap(type -> type.getFullyQualifiedName())
                .orElse(call.findAncestor(ClassOrInterfaceDeclaration.class)
                        .map(ClassOrInterfaceDeclaration::getNameAsString).orElse(""));
    }

    private static String containingMethod(MethodCallExpr call) {
        return call.findAncestor(com.github.javaparser.ast.body.MethodDeclaration.class)
                .map(method -> method.getNameAsString()).orElse("");
    }

    private static String simpleName(String qualified) {
        int separator = qualified.lastIndexOf('.');
        return separator >= 0 ? qualified.substring(separator + 1) : qualified;
    }

    private static String inferEar(String sourceFile) {
        String lower = sourceFile.toLowerCase(Locale.ROOT);
        if (lower.contains("ear")) {
            String[] segments = sourceFile.replace('\\', '/').split("/");
            for (String segment : segments)
                if (segment.toLowerCase(Locale.ROOT).contains("ear")) return segment;
        }
        return "";
    }

    private static String toBeanJson(EjbBinding binding) {
        return "{\"kind\":\"EJB_BINDING\",\"sourceFile\":\"" + escape(binding.sourceFile())
                + "\",\"ejbName\":\"" + escape(binding.ejbName())
                + "\",\"ejbKind\":\"" + escape(binding.kind())
                + "\",\"implementation\":\"" + escape(binding.implementation())
                + "\",\"home\":\"" + escape(binding.home())
                + "\",\"remote\":\"" + escape(binding.remote())
                + "\",\"local\":\"" + escape(binding.local())
                + "\",\"jndiName\":\"" + escape(binding.jndiName())
                + "\",\"earName\":\"" + escape(binding.ear()) + "\"}";
    }

    private static String toLookupJson(JndiLookup lookup, String sha) {
        EjbBinding target = lookup.target();
        return "{\"kind\":\"JNDI_RESOLUTION\",\"sourceFile\":\"" + escape(lookup.sourceFile())
                + "\",\"callerType\":\"" + escape(lookup.callerType())
                + "\",\"callerMethod\":\"" + escape(lookup.methodName())
                + "\",\"line\":" + lookup.line()
                + ",\"expression\":\"" + escape(lookup.expression())
                + "\",\"lookupName\":\"" + escape(lookup.jndiName())
                + "\",\"resolved\":" + lookup.resolved()
                + ",\"targetEjb\":\"" + escape(target == null ? "" : target.ejbName())
                + "\",\"targetImplementation\":\"" + escape(target == null ? "" : target.implementation())
                + "\",\"targetEar\":\"" + escape(target == null ? "" : target.ear())
                + "\",\"sha256\":\"" + sha + "\"}";
    }

    private static String escape(String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n").replace("\r", "\\r").replace("\t", "\\t");
    }

    private record JavaFacts(Map<String, String> constants,
                             List<EjbBinding> beans,
                             List<JndiLookup> lookups) {
    }

    private record EjbBinding(String sourceFile, String ejbName, String kind,
                              String implementation, String home, String remote,
                              String local, String jndiName, String ear) {
    }

    private record JndiLookup(String sourceFile, String callerType,
                              String methodName, int line, String expression,
                              String jndiName, boolean resolved,
                              EjbBinding target) {
    }

    private static final class Totals {
        long descriptorFiles;
        long bindingFiles;
        long javaFiles;
        long ejbBeans;
        long ejbRefs;
        long jndiLookups;
        long resolved;
        long unresolved;
        long parseFailures;
    }
}
