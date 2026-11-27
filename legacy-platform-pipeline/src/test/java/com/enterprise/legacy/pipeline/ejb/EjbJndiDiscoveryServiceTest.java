package com.enterprise.legacy.pipeline.ejb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EjbJndiDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void discoversEjb21DescriptorEjb3AndJndiLookups() throws Exception {
        Path source = tempDir.resolve("ear");
        Files.createDirectories(source);
        Files.writeString(source.resolve("ejb-jar.xml"),
                """
                <?xml version="1.0"?>
                <ejb-jar>
                  <enterprise-beans>
                    <session>
                      <ejb-name>OrderServiceBean</ejb-name>
                      <home>com.example.OrderHome</home>
                      <remote>com.example.OrderRemote</remote>
                      <ejb-class>com.example.OrderBean</ejb-class>
                      <session-type>Stateless</session-type>
                    </session>
                    <entity>
                      <ejb-name>CustomerEntity</ejb-name>
                      <local-home>com.example.CustomerLocalHome</local-home>
                      <local>com.example.CustomerLocal</local>
                      <ejb-class>com.example.CustomerBean</ejb-class>
                    </entity>
                  </enterprise-beans>
                </ejb-jar>
                """, StandardCharsets.UTF_8);
        Files.writeString(source.resolve("ibm-ejb-jar-bnd.xmi"),
                """
                <?xml version="1.0"?>
                <EJBBindings>
                  <ejbRef ejbName="OrderServiceBean" jndiName="ejb/OrderService"/>
                  <ejbRef ejbName="CustomerEntity" jndiName="ejb/CustomerEntity"/>
                </EJBBindings>
                """, StandardCharsets.UTF_8);
        Files.writeString(source.resolve("OrderClient.java"),
                """
                import javax.naming.InitialContext;
                import javax.ejb.Stateless;
                import javax.ejb.EJB;

                @Stateless
                public class OrderClient {
                    @EJB(name="orderService", mappedName="ejb/OrderService")
                    private Object orderService;

                    public void call() throws Exception {
                        Object found = new InitialContext().lookup("ejb/OrderService");
                        Object missing = new InitialContext().lookup("ejb/Missing");
                    }
                }
                """, StandardCharsets.UTF_8);

        EjbDiscoverySummary summary =
                new EjbJndiDiscoveryService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.descriptorFiles());
        assertEquals(1, summary.bindingFiles());
        assertEquals(1, summary.javaFiles());
        assertEquals(3, summary.beans());
        assertTrue(summary.bindings() >= 2);
        assertTrue(summary.lookups() >= 3);
        assertTrue(summary.resolvedLookups() >= 1);
        assertTrue(summary.unresolvedLookups() >= 1);
        assertEquals(0, summary.parseFailures());

        String jsonl = Files.readString(
                tempDir.resolve("output/ear.ejb-jndi.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"EJB_BEAN\""));
        assertTrue(jsonl.contains("\"ejbName\":\"OrderServiceBean\""));
        assertTrue(jsonl.contains("\"kind\":\"JNDI_BINDING\""));
        assertTrue(jsonl.contains("\"kind\":\"JNDI_LOOKUP\""));
        assertTrue(jsonl.contains("\"jndiName\":\"ejb/Missing\""));
    }

    @Test
    void rerunUsesCheckpointAndChangedJavaIsReparsed() throws Exception {
        Path source = tempDir.resolve("ear");
        Files.createDirectories(source);
        Path javaFile = source.resolve("Bean.java");
        Files.writeString(javaFile,
                "@javax.ejb.Stateful public class Bean {}",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        EjbJndiDiscoveryService service = new EjbJndiDiscoveryService();

        EjbDiscoverySummary first = service.discover(source, output);
        EjbDiscoverySummary second = service.discover(source, output);

        assertEquals(1, first.beans());
        assertEquals(1, second.unchangedFiles());
        assertEquals(0, second.beans());

        Files.writeString(javaFile,
                "@javax.ejb.Stateless public class Bean {}",
                StandardCharsets.UTF_8);
        EjbDiscoverySummary changed = service.discover(source, output);
        assertEquals(1, changed.beans());
    }

    @Test
    void malformedDescriptorIsRecordedAndDoesNotStopDiscovery() throws Exception {
        Path source = tempDir.resolve("ear");
        Files.createDirectories(source);
        Files.writeString(source.resolve("ejb-jar.xml"),
                "<ejb-jar><enterprise-beans>",
                StandardCharsets.UTF_8);

        EjbDiscoverySummary summary =
                new EjbJndiDiscoveryService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.parseFailures());
        assertEquals(0, summary.beans());
    }
}
