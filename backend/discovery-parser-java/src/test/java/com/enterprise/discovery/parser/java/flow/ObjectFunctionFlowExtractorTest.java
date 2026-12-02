package com.enterprise.discovery.parser.java.flow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class ObjectFunctionFlowExtractorTest {
    @TempDir
    Path tempDir;

    @Test
    void extractsLiteralVariableAndXmlResolvedObjectFunctionsFromEntryFlow()
            throws Exception {
        Path repository = tempDir.resolve("orders");
        Path source = repository.resolve("src/com/example");
        Path output = tempDir.resolve("orders_DISCOVER");
        Files.createDirectories(source);
        Files.createDirectories(output);
        Files.writeString(source.resolve("OrderAction.java"),
                """
                package com.example;
                public class OrderAction {
                  public void execute() {
                    IOrderService service = new OrderService();
                    service.process();
                  }
                }
                """);
        Files.writeString(source.resolve("OrderService.java"),
                """
                package com.example;
                public interface IOrderService { void process(); }
                class OrderService implements IOrderService {
                  public void process() {
                    String remittance = "REMIT.056";
                    String keyIn = ObjectFunctionConfig.getInstance()
                        .getObjectFunctionIN("getCAWorkInfo");
                    String keyResultCA = ObjectFunctionConfig.getInstance()
                        .getObjectFunctionOUT("getCAWorkInfo");
                    BricContainer container = new BricContainer();
                    container.createRowSet("PPCA.013", "CARD");
                    container.createRowSet(remittance, "CARD");
                    container.createRowSet(keyIn, "CARD");
                  }
                }
                """);
        Files.writeString(source.resolve("ObjectFunctionConfig.java"),
                """
                package com.example;
                public class ObjectFunctionConfig {
                  public static ObjectFunctionConfig getInstance() { return new ObjectFunctionConfig(); }
                  public String getObjectFunctionIN(String key) { return key; }
                  public String getObjectFunctionOUT(String key) { return key; }
                }
                """);
        Files.writeString(source.resolve("BricContainer.java"),
                """
                package com.example;
                public class BricContainer {
                  public Object createRowSet(String key, String module) { return null; }
                }
                """);
        Files.writeString(repository.resolve("ObjectFunctionConfig.xml"),
                """
                <beans><entry key="getCAWorkInfo" value="CIF.049/CIF.549"/></beans>
                """);
        Files.writeString(output.resolve("struts-output.jsonl"),
                """
                {"kind":"STRUTS_ACTION","actionPath":"/orders","actionType":"com.example.OrderAction","sourceFile":"struts.xml"}
                """);

        ObjectFunctionFlowSummary summary = new ObjectFunctionFlowExtractor().extract(
                repository, output.resolve("struts-output.jsonl"),
                output.resolve("object-function-flow-output.jsonl"));

        String jsonl = Files.readString(
                output.resolve("object-function-flow-output.jsonl"),
                StandardCharsets.UTF_8);
        assertEquals(4, summary.objectFunctionCalls(), jsonl);
        assertTrue(jsonl.contains("\"objectFunction\":\"PPCA.013\""));
        assertTrue(jsonl.contains("\"objectFunction\":\"REMIT.056\""));
        assertTrue(jsonl.contains("\"objectFunction\":\"CIF.049\""));
        assertTrue(jsonl.contains("\"objectFunction\":\"CIF.549\""));
        assertTrue(jsonl.contains("\"resolutionKind\":\"XML\""));
        assertTrue(jsonl.contains("\"callPath\":[\"com.example.OrderAction.execute(0)\","));
    }

    @Test
    void startsServletFlowsOnlyFromHttpLifecycleMethods() throws Exception {
        Path repository = tempDir.resolve("servlet-orders");
        Path source = repository.resolve("src/com/example");
        Path output = tempDir.resolve("servlet-orders_DISCOVER");
        Files.createDirectories(source);
        Files.createDirectories(output);
        Files.writeString(source.resolve("OrderServlet.java"),
                """
                package com.example;
                public class OrderServlet {
                  public void doPost() {
                    BricContainer container = new BricContainer();
                    container.createRowSet("CIF.049", "CARD");
                  }
                  public void helperNotRouted() {
                    BricContainer container = new BricContainer();
                    container.createRowSet("IGNORED.999", "CARD");
                  }
                }
                """);
        Files.writeString(source.resolve("BricContainer.java"),
                """
                package com.example;
                public class BricContainer {
                  public Object createRowSet(String key, String module) { return null; }
                }
                """);
        Files.writeString(output.resolve("struts-output.jsonl"),
                """
                {"kind":"SERVLET","servletName":"OrderServlet","servletClass":"com.example.OrderServlet","sourceFile":"web.xml"}
                """);

        new ObjectFunctionFlowExtractor().extract(
                repository, output.resolve("struts-output.jsonl"),
                output.resolve("object-function-flow-output.jsonl"));

        String jsonl = Files.readString(
                output.resolve("object-function-flow-output.jsonl"));
        assertTrue(jsonl.contains("\"entryType\":\"SERVLET\""));
        assertTrue(jsonl.contains("\"objectFunction\":\"CIF.049\""));
        assertTrue(!jsonl.contains("IGNORED.999"));
    }
}
