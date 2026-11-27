package com.enterprise.discovery.parser.java.ejb;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import com.fasterxml.jackson.databind.ObjectMapper;

class EjbJndiParserTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesEjb21Ej3AnnotationsAndJndiLookups() throws Exception {
        Path root = tempDir.resolve("ear");
        Files.createDirectories(root);
        Files.writeString(root.resolve("ejb-jar.xml"),
                """
                <ejb-jar><enterprise-beans>
                  <session><ejb-name>OrderBean</ejb-name><home>com.example.OrderHome</home>
                  <remote>com.example.OrderRemote</remote><ejb-class>com.example.OrderBean</ejb-class></session>
                </enterprise-beans></ejb-jar>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("ibm-ejb-jar-bnd.xmi"),
                """
                <EJBBindings><ejbRef ejbName="OrderBean" jndiName="ejb/OrderBean"/></EJBBindings>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("OrderClient.java"),
                """
                import javax.ejb.Stateless;
                @Stateless
                public class OrderClient {
                    public Object lookup() throws Exception {
                        return new javax.naming.InitialContext().lookup("ejb/OrderBean");
                    }
                }
                """, StandardCharsets.UTF_8);

        EjbDiscoverySummary summary = new EjbJndiParser().parseBatch(
                List.of(root.resolve("ejb-jar.xml"),
                        root.resolve("ibm-ejb-jar-bnd.xmi"),
                        root.resolve("OrderClient.java")),
                root, tempDir.resolve("ejb-output.jsonl"));

        assertEquals(1, summary.javaFiles());
        assertEquals(2, summary.ejbBeans());
        assertEquals(1, summary.lookups());
        assertEquals(1, summary.resolvedLookups());
        assertEquals(0, summary.unresolvedLookups());
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(tempDir.resolve("ejb-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"EJB_BINDING\""));
        assertTrue(jsonl.contains("\"kind\":\"EJB_BEAN\""));
        assertTrue(jsonl.contains("\"jndiName\":\"ejb/OrderBean\""));
        ObjectMapper mapper = new ObjectMapper();
        for (String line : jsonl.lines().toList()) {
            mapper.readTree(line);
        }
    }
}
