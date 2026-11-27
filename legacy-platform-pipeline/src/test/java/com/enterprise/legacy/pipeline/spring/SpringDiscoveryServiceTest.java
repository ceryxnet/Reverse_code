package com.enterprise.legacy.pipeline.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpringDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void discoversXmlBeansWiringAopTransactionsAndJavaAnnotations() throws Exception {
        Path source = tempDir.resolve("spring");
        Files.createDirectories(source);
        Files.writeString(source.resolve("application-context.xml"),
                """
                <?xml version="1.0"?>
                <beans xmlns="http://www.springframework.org/schema/beans"
                       xmlns:aop="http://www.springframework.org/schema/aop"
                       xmlns:tx="http://www.springframework.org/schema/tx">
                  <bean id="orderDao" class="com.example.OrderDao" scope="prototype"/>
                  <bean id="orderService" class="com.example.OrderService">
                    <property name="dao"><ref bean="orderDao"/></property>
                  </bean>
                  <bean id="missingService" class="com.example.MissingService">
                    <property name="missing"><ref bean="notPresent"/></property>
                  </bean>
                  <tx:advice id="txAdvice" transaction-manager="txManager">
                    <tx:attributes>
                      <tx:method name="save*" propagation="REQUIRED"/>
                    </tx:attributes>
                  </tx:advice>
                  <aop:config>
                    <aop:advisor id="txAdvisor" advice-ref="txAdvice"
                                 pointcut="execution(* com.example.*.*(..))"/>
                  </aop:config>
                </beans>
                """, StandardCharsets.UTF_8);
        Files.writeString(source.resolve("PaymentService.java"),
                """
                package com.example;

                @org.springframework.stereotype.Service
                public class PaymentService {
                    @org.springframework.transaction.annotation.Transactional(
                        propagation=Propagation.REQUIRES_NEW,
                        rollbackFor=RuntimeException.class)
                    public void pay() {}

                    @org.springframework.aop.Before("execution(* com.example.*.*(..))")
                    public void audit() {}
                }
                """, StandardCharsets.UTF_8);

        SpringDiscoverySummary summary =
                new SpringDiscoveryService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.xmlFiles());
        assertEquals(1, summary.javaFiles());
        assertTrue(summary.beans() >= 4);
        assertEquals(1, summary.unresolvedWires());
        assertTrue(summary.transactionBoundaries() >= 2);
        assertTrue(summary.aopFacts() >= 2);
        assertEquals(0, summary.parseFailures());

        String jsonl = Files.readString(
                tempDir.resolve("output/spring.spring-facts.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"SPRING_BEAN\""));
        assertTrue(jsonl.contains("\"id\":\"orderService\""));
        assertTrue(jsonl.contains("\"kind\":\"SPRING_TRANSACTION\""));
        assertTrue(jsonl.contains("\"kind\":\"SPRING_AOP\""));
        assertTrue(jsonl.contains("\"kind\":\"SPRING_BEAN\""));
    }

    @Test
    void rerunIsIncrementalAndChangedContextIsReparsed() throws Exception {
        Path source = tempDir.resolve("spring");
        Files.createDirectories(source);
        Path context = source.resolve("spring-context.xml");
        Files.writeString(context,
                "<beans><bean id=\"one\" class=\"com.example.One\"/></beans>",
                StandardCharsets.UTF_8);
        Path output = tempDir.resolve("output");
        SpringDiscoveryService service = new SpringDiscoveryService();

        SpringDiscoverySummary first = service.discover(source, output);
        SpringDiscoverySummary second = service.discover(source, output);
        assertEquals(1, first.beans());
        assertEquals(1, second.unchangedFiles());

        Files.writeString(context,
                "<beans><bean id=\"two\" class=\"com.example.Two\"/></beans>",
                StandardCharsets.UTF_8);
        SpringDiscoverySummary changed = service.discover(source, output);
        assertEquals(1, changed.beans());
        assertEquals(0, changed.unchangedFiles());
    }

    @Test
    void malformedXmlIsRecordedAsParseFailure() throws Exception {
        Path source = tempDir.resolve("spring");
        Files.createDirectories(source);
        Files.writeString(source.resolve("spring-context.xml"),
                "<beans><bean id=\"broken\"",
                StandardCharsets.UTF_8);

        SpringDiscoverySummary summary =
                new SpringDiscoveryService().discover(source, tempDir.resolve("output"));

        assertEquals(1, summary.parseFailures());
        assertEquals(0, summary.beans());
    }
}
