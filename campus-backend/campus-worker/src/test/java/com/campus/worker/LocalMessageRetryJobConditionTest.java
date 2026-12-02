package com.campus.worker;

import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.env.MapPropertySource;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class LocalMessageRetryJobConditionTest {
    @Test
    void messagesRemainPendingWhenMessagingIsDisabled() {
        assertJobCount("false", 0);
        assertJobCount("true", 1);
    }

    private void assertJobCount(String enabled, int expected) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.getEnvironment().getPropertySources().addFirst(
                    new MapPropertySource("test", Map.of("campus.mq.enabled", enabled)));
            context.addBeanFactoryPostProcessor(factory -> {
                for (String name : factory.getBeanDefinitionNames()) {
                    factory.getBeanDefinition(name).setLazyInit(true);
                }
            });
            context.register(LocalMessageRetryJob.class);
            context.refresh();
            assertEquals(expected, context.getBeanNamesForType(LocalMessageRetryJob.class, false, false).length);
        }
    }
}
