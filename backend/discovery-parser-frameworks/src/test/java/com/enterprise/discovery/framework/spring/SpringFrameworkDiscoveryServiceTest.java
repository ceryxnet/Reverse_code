package com.enterprise.discovery.framework.spring;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

class SpringFrameworkDiscoveryServiceTest {
    @TempDir
    Path tempDir;

    @Test
    void discoversJndiProxyInterfaceWiringAndTransactions() throws Exception {
        Path root = tempDir.resolve("spring-ear");
        Files.createDirectories(root);
        Files.writeString(root.resolve("applicationContext.xml"),
                """
                <beans xmlns:aop="http://www.springframework.org/schema/aop"
                       xmlns:tx="http://www.springframework.org/schema/tx"
                       xmlns:jee="http://www.springframework.org/schema/jee">
                  <bean id="orderDao" class="com.example.OrderDao"/>
                  <bean id="orderService" class="com.example.OrderService">
                    <property name="orderDao"><ref bean="orderDao"/></property>
                  </bean>
                  <jee:jndi-lookup id="orderRemote" jndi-name="ejb/OrderService"/>
                  <tx:advice id="txAdvice" transaction-manager="txManager">
                    <tx:attributes><tx:method name="save*" propagation="REQUIRED"/></tx:attributes>
                  </tx:advice>
                  <aop:config><aop:advisor advice-ref="txAdvice" pointcut="execution(* com.example.*.*(..))"/></aop:config>
                </beans>
                """, StandardCharsets.UTF_8);
        Files.writeString(root.resolve("PaymentService.java"),
                """
                @org.springframework.stereotype.Service
                public class PaymentService {
                    @org.springframework.transaction.annotation.Transactional(
                        propagation=Propagation.REQUIRES_NEW,
                        readOnly=false,
                        rollbackFor=RuntimeException.class)
                    public void pay() {}
                }
                """, StandardCharsets.UTF_8);

        SpringDiscoverySummary summary =
                new SpringFrameworkDiscoveryService().discover(root,
                        tempDir.resolve("spring_discovery.jsonl"));

        assertEquals(1, summary.xmlFiles());
        assertEquals(1, summary.javaFiles());
        assertEquals(3, summary.beans());
        assertEquals(1, summary.wiringEdges());
        assertEquals(2, summary.transactions());
        assertEquals(2, summary.aopRules());
        assertEquals(1, summary.ejbProxyBeans());
        assertEquals(0, summary.parseFailures());
        String jsonl = Files.readString(tempDir.resolve("spring_discovery.jsonl"),
                StandardCharsets.UTF_8);
        assertTrue(jsonl.contains("\"kind\":\"SPRING_BEAN\""));
        assertTrue(jsonl.contains("\"kind\":\"SPRING_WIRING_EDGE\""));
        assertTrue(jsonl.contains("\"kind\":\"SPRING_TRANSACTION\""));
        assertTrue(jsonl.contains("\"kind\":\"SPRING_EJB_PROXY\""));
        assertTrue(jsonl.contains("ejb/OrderService"));
    }
}
