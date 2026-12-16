package com.mongo_redis.books;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheManager;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.RedisSerializationContext;
import org.springframework.data.redis.serializer.RedisSerializer;

import java.time.Duration;

@Configuration
@EnableCaching
public class CacheConfig {

    private final ClassLoader classLoader = getClass().getClassLoader();

    @Bean
    public RedisCacheManager cacheManager(RedisConnectionFactory connectionFactory) {
        RedisCacheConfiguration defaults = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(Duration.ofMinutes(10))
                .disableCachingNullValues()
                .serializeKeysWith(RedisSerializationContext.SerializationPair.fromSerializer(RedisSerializer.string()))
                .serializeValuesWith(RedisSerializationContext.SerializationPair.fromSerializer(RedisSerializer.java(classLoader)));

        // With Lettuce, puts/clears default to fire-and-forget, so @CacheEvict could still be
        // running after the HTTP response is sent and a follow-up search would read stale data.
        RedisCacheWriter writer = RedisCacheWriter.create(connectionFactory, c -> c.immediateWrites());

        return RedisCacheManager.builder(writer)
                .cacheDefaults(defaults)
                .build();
    }

    @Bean
    public RedisTemplate<String, PageResponseDto<BookDto>> bookSearchRedisTemplate(
            RedisConnectionFactory connectionFactory) {
        RedisTemplate<String, PageResponseDto<BookDto>> template = new RedisTemplate<>();
        template.setConnectionFactory(connectionFactory);
        template.setKeySerializer(RedisSerializer.string());
        template.setValueSerializer(RedisSerializer.java(classLoader));
        template.afterPropertiesSet();
        return template;
    }

}