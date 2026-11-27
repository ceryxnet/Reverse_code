package com.enterprise.discovery.framework.struts;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class StrutsDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void discoversCompleteStrutsNavigationAndValidation() throws Exception {
        Path root = tempDir.resolve("frontend-ear");
        Files.createDirectories(root);
        Files.writeString(root.resolve("struts-config.xml"),
                """
                <struts-config>
                  <form-beans>
                    <form-bean name="orderForm" type="org.apache.struts.action.DynaActionForm">
                      <form-property name="amount" type="java.lang.String"/>
                    </form-bean>
                  </form-beans>
                  <global-forwards>
                    <forward name="home" path="/jsp/home.jsp"/>
                  </global-forwards>
                  <action-mappings>
                    <action path="/orders" type="com.example.OrderDispatchAction"
                            name="orderForm" parameter="method" scope="request" validate="true">
                      <forward name="success" path="/jsp/order.jsp"/>
                      <forward name="error" path="/jsp/error.jsp"/>
                    </action>
                  </action-mappings>
                </struts-config>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("validation.xml"),
                """
                <form-validation>
                  <formset><form name="orderForm">
                    <field property="amount">
                      <field-validator type="required"/>
                      <field-validator type="mask">
                        <var><var-name>mask</var-name><var-value>[0-9]+</var-value></var>
                      </field-validator>
                    </field>
                  </form></formset>
                </form-validation>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("order.jsp"),
                """
                <%@ taglib uri="/WEB-INF/struts-html.tld" prefix="html" %>
                <html:form action="/orders.do">
                  <html:text property="amount"/>
                  <jsp:include page="/jsp/header.jsp"/>
                </html:form>
                """, StandardCharsets.UTF_8);

        StrutsDiscoverySummary summary =
                new StrutsDiscoveryService().discover(root,
                        tempDir.resolve("struts_discovery.jsonl"));

        assertEquals(2, summary.xmlFiles());
        assertEquals(1, summary.jspFiles());
        assertEquals(1, summary.formBeans());
        assertEquals(1, summary.actions());
        assertEquals(2, summary.forwards());
        assertEquals(1, summary.globalForwards());
        assertEquals(2, summary.validationRules());
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(tempDir.resolve("struts_discovery.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"STRUTS_ACTION\""));
        assertTrue(jsonl.contains("\"parameter\":\"method\""));
        assertTrue(jsonl.contains("\"kind\":\"STRUTS_VALIDATION\""));
        assertTrue(jsonl.contains("\"kind\":\"JSP_SCREEN\""));
    }
}
