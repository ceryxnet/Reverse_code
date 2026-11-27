package com.enterprise.discovery.parser.java.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

class SpringXmlAndAnnotationParserTest {
    @TempDir
    Path tempDir;

    @Test
    void parsesSpringXmlBeansTxAdviceAndJavaAnnotations() throws Exception {
        Path root = tempDir.resolve("spring");
        Files.createDirectories(root);
        Files.writeString(root.resolve("application-context.xml"),
                """
                <beans xmlns:tx="http://www.springframework.org/schema/tx">
                  <bean id="orderDao" class="com.example.OrderDao"/>
                  <bean id="orderService" class="com.example.OrderService">
                    <property name="dao"><ref bean="orderDao"/></property>
                  </bean>
                  <tx:advice id="txAdvice" transaction-manager="txManager">
                    <tx:attributes><tx:method name="save*" propagation="REQUIRED"/></tx:attributes>
                  </tx:advice>
                </beans>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("PaymentService.java"),
                """
                @org.springframework.stereotype.Service
                public class PaymentService {
                    @org.springframework.transaction.annotation.Transactional(
                        propagation=Propagation.REQUIRES_NEW,
                        rollbackFor=RuntimeException.class)
                    public void pay() {}
                }
                """, StandardCharsets.UTF_8);

        SpringDiscoverySummary summary =
                new SpringXmlAndAnnotationParser().parseBatch(
                        List.of(root.resolve("application-context.xml"),
                                root.resolve("PaymentService.java")),
                        root, tempDir.resolve("spring-output.jsonl"));

        assertEquals(1, summary.xmlFiles());
        assertEquals(1, summary.javaFiles());
        assertEquals(3, summary.beans());
        assertEquals(2, summary.transactions());
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(tempDir.resolve("spring-output.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"beanName\":\"orderService\""));
        assertTrue(jsonl.contains("\"kind\":\"SPRING_TRANSACTION\""));
        assertTrue(jsonl.contains("\"methodName\":\"pay\""));
    }
}
