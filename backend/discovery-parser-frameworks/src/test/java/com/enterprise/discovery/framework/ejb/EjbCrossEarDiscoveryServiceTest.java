package com.enterprise.discovery.framework.ejb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class EjbCrossEarDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void resolvesConstantBasedCrossEarRemoteLookup() throws Exception {
        Path root = tempDir.resolve("ears");
        Files.createDirectories(root.resolve("frontend-ear"));
        Files.createDirectories(root.resolve("back-end-ear"));
        Files.writeString(root.resolve("back-end-ear/ejb-jar.xml"),
                """
                <ejb-jar><enterprise-beans>
                  <session>
                    <ejb-name>OrderServiceBean</ejb-name>
                    <home>com.example.OrderHome</home>
                    <remote>com.example.OrderRemote</remote>
                    <ejb-class>com.example.OrderBean</ejb-class>
                    <session-type>Stateless</session-type>
                  </session>
                </enterprise-beans></ejb-jar>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("back-end-ear/ibm-ejb-jar-bnd.xmi"),
                """
                <EJBBindings><ejbRef ejbName="OrderServiceBean" jndiName="ejb/OrderService"/></EJBBindings>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("frontend-ear/OrderAction.java"),
                """
                package com.example;
                public class OrderAction {
                    public static final String JNDI_NAME = "ejb/OrderService";
                    public Object execute() throws Exception {
                        return new javax.naming.InitialContext().lookup(JNDI_NAME);
                    }
                }
                """, StandardCharsets.UTF_8);

        EjbDiscoverySummary summary =
                new EjbCrossEarDiscoveryService().discover(root,
                        tempDir.resolve("ejb_discovery.jsonl"));

        assertEquals(1, summary.descriptorFiles());
        assertEquals(1, summary.bindingFiles());
        assertEquals(1, summary.javaFiles());
        assertEquals(1, summary.ejbBeans());
        assertEquals(1, summary.jndiLookups());
        assertEquals(1, summary.resolvedCrossEarLookups());
        assertEquals(0, summary.unresolvedLookups());
        String jsonl = Files.readString(tempDir.resolve("ejb_discovery.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"JNDI_RESOLUTION\""));
        assertTrue(jsonl.contains("\"resolved\":true"));
        assertTrue(jsonl.contains("\"targetEjb\":\"OrderServiceBean\""));
    }
}
