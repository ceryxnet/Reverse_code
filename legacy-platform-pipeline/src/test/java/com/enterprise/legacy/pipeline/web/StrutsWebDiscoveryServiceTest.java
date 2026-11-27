package com.enterprise.legacy.pipeline.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class StrutsWebDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void discoversStrutsActionsFormsTilesValidationAndJsp() throws Exception {
        Path source = tempDir.resolve("web");
        Files.createDirectories(source);
        Files.writeString(source.resolve("struts-config.xml"),
                """
                <?xml version="1.0"?>
                <struts-config>
                  <form-beans>
                    <form-bean name="orderForm" type="com.example.OrderForm"/>
                  </form-beans>
                  <action-mappings>
                    <action path="/orders" type="com.example.OrderAction"
                            name="orderForm" scope="request" input="/order.jsp" validate="true">
                      <forward name="success" path="/orderSuccess.jsp"/>
                      <forward name="failure" path="retry"/>
                    </action>
                  </action-mappings>
                </struts-config>
                """, StandardCharsets.UTF_8);
        Files.writeString(source.resolve("tiles-defs.xml"),
                """
                <?xml version="1.0"?>
                <tiles-definitions>
                  <definition name="main" path="/layout.jsp">
                    <put name="title" value="Orders"/>
                  </definition>
                </tiles-definitions>
                """, StandardCharsets.UTF_8);
        Files.writeString(source.resolve("validation.xml"),
                """
                <?xml version="1.0"?>
                <form-validation>
                  <formset>
                    <form name="orderForm">
                      <field property="amount">
                        <field-validator type="required"/>
                        <field-validator type="float"/>
                      </field>
                    </form>
                  </formset>
                </form-validation>
                """, StandardCharsets.UTF_8);
        Files.writeString(source.resolve("order.jsp"),
                """
                <%@ taglib uri="/WEB-INF/struts-html.tld" prefix="html" %>
                <html><head><title>Orders</title></head>
                <html:form action="/orders.do">
                  <a href="/orders.do?action=edit">Edit</a>
                </html:form>
                <% String status = "open"; %>
                </html>
                """, StandardCharsets.UTF_8);

        Path output = tempDir.resolve("output");
        WebDiscoverySummary summary =
                new StrutsWebDiscoveryService().discover(source, output);

        assertEquals(3, summary.xmlFiles());
        assertEquals(1, summary.jspFiles());
        assertEquals(1, summary.actions());
        assertEquals(1, summary.formBeans());
        assertEquals(1, summary.tiles());
        assertEquals(1, summary.validations());
        assertEquals(0, summary.parseFailures());

        String jsonl = Files.readString(
                output.resolve(source.getFileName() + ".web-facts.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"STRUTS_ACTION\""));
        assertTrue(jsonl.contains("\"path\":\"/orders\""));
        assertTrue(jsonl.contains("\"kind\":\"FORM_BEAN\""));
        assertTrue(jsonl.contains("\"kind\":\"TILE\""));
        assertTrue(jsonl.contains("\"kind\":\"VALIDATION\""));
        assertTrue(jsonl.contains("\"kind\":\"JSP\""));
        assertTrue(jsonl.contains("\"title\":\"Orders\""));
    }

    @Test
    void rerunIsIncrementalAndChangedXmlIsReparsed() throws Exception {
        Path source = tempDir.resolve("web");
        Files.createDirectories(source);
        Path struts = source.resolve("struts-config.xml");
        Files.writeString(struts,
                "<struts-config><action-mappings><action path=\"/one\""
                        + " type=\"com.example.One\"/></action-mappings></struts-config>",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        StrutsWebDiscoveryService service = new StrutsWebDiscoveryService();

        WebDiscoverySummary first = service.discover(source, output);
        WebDiscoverySummary second = service.discover(source, output);

        assertEquals(1, first.actions());
        assertEquals(1, second.unchangedFiles());
        assertEquals(1, second.actions());

        Files.writeString(struts,
                "<struts-config><action-mappings><action path=\"/two\""
                        + " type=\"com.example.Two\"/></action-mappings></struts-config>",
                StandardCharsets.UTF_8);
        WebDiscoverySummary changed = service.discover(source, output);
        assertEquals(1, changed.actions());
        assertEquals(0, changed.unchangedFiles());
    }

    @Test
    void malformedXmlIsRecordedAsParseFailure() throws Exception {
        Path source = tempDir.resolve("web");
        Files.createDirectories(source);
        Files.writeString(source.resolve("struts-config.xml"),
                "<struts-config><action-mappings>",
                StandardCharsets.UTF_8);

        WebDiscoverySummary summary =
                new StrutsWebDiscoveryService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.parseFailures());
        assertEquals(0, summary.actions());
    }
}
