package com.voxai.cc.command;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.core.StringRedisTemplate;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;

class AiSessionEventControllerWiringTest {

    @Test
    void controllerStartsWhenBothRedisTemplatesExist() {
        try (AnnotationConfigApplicationContext context =
                     new AnnotationConfigApplicationContext(WiringConfig.class)) {
            assertNotNull(context.getBean(AiSessionEventController.class));
        }
    }

    @Configuration
    @Import(AiSessionEventController.class)
    static class WiringConfig {
        @Bean
        static PropertySourcesPlaceholderConfigurer placeholders() {
            return new PropertySourcesPlaceholderConfigurer();
        }

        @Bean
        RedisTemplate<Object, Object> redisTemplate() {
            return mock(RedisTemplate.class);
        }

        @Bean
        StringRedisTemplate stringRedisTemplate() {
            return mock(StringRedisTemplate.class);
        }

        @Bean
        AiSessionHandler aiSessionHandler() {
            return mock(AiSessionHandler.class);
        }
    }
}
