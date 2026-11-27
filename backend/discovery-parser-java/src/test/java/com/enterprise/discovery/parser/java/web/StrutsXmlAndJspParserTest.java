package com.enterprise.discovery.parser.java.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class StrutsXmlAndJspParserTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesStrutsActionsValidationAndJsp() throws Exception {
        Path root = tempDir.resolve("web");
        Files.createDirectories(root);
        Files.writeString(root.resolve("struts-config.xml"),
                """
                <struts-config>
                  <form-beans><form-bean name="orderForm" type="com.example.OrderForm"/></form-beans>
                  <action-mappings>
                    <action path="/orders" type="com.example.OrderAction" name="orderForm" input="/order.jsp">
                      <forward name="success" path="/success.jsp"/>
                    </action>
                  </action-mappings>
                </struts-config>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("validation.xml"),
                """
                <form-validation><formset><form name="orderForm">
                  <field property="amount"><field-validator type="required"/></field>
                </form></formset></form-validation>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("order.jsp"),
                """
                <%@ taglib uri="/WEB-INF/struts-html.tld" prefix="html" %>
                <html:form action="/orders.do"><jsp:forward page="/next.jsp"/></html:form>
                """, StandardCharsets.UTF_8);

        WebDiscoverySummary summary =
                new StrutsXmlAndJspParser(new ObjectMapper()).parseBatch(
                        List.of(root.resolve("struts-config.xml"),
                                root.resolve("validation.xml"),
                                root.resolve("order.jsp")),
                        root, tempDir.resolve("web-output.jsonl"));

        assertEquals(2, summary.xmlFiles());
        assertEquals(1, summary.jspFiles());
        assertEquals(1, summary.actions());
        assertEquals(1, summary.forwards());
        assertEquals(1, summary.validationRules());
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(tempDir.resolve("web-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"actionPath\":\"/orders\""));
        assertTrue(jsonl.contains("\"kind\":\"WEB_VALIDATION\""));
        assertTrue(jsonl.contains("\"kind\":\"JSP\""));
    }

    @Test
    void parsesActionsWithExternalDtdOfflineAndLegacyJspEncoding() throws Exception {
        Path root = tempDir.resolve("offline-struts");
        Files.createDirectories(root);
        Files.writeString(root.resolve("struts-config.xml"),
                """
                <?xml version="1.0" encoding="UTF-8"?>
                <!DOCTYPE struts-config PUBLIC "-//Apache Software Foundation//DTD Struts Configuration 1.1//EN"
                  "http://jakarta.apache.org/struts/dtds/struts-config_1_1.dtd">
                <struts-config><action-mappings>
                  <action path="/orders" name="orderForm"
                    type="com.example.OrderAction"/>
                </action-mappings></struts-config>
                """, StandardCharsets.UTF_8);
        Files.write(root.resolve("legacy.jsp"), new byte[] {
                '<', 'h', '1', '>', 'c', 'a', 'f', (byte) 0xE8, '<', '/', 'h', '1', '>'
        });

        WebDiscoverySummary summary = new StrutsXmlAndJspParser(new ObjectMapper())
                .parseBatch(List.of(root.resolve("struts-config.xml"),
                                root.resolve("legacy.jsp")),
                        root, tempDir.resolve("web.jsonl"));

        assertEquals(1, summary.actions());
        assertEquals(0, summary.parseFailures());
        assertEquals(2, summary.xmlFiles() + summary.jspFiles());
    }
}
