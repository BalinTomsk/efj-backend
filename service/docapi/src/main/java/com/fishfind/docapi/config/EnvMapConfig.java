package com.fishfind.docapi.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fishfind.docapi.repo.EnvMapClient;
import com.fishfind.docapi.repo.EnvMapRepository;
import com.fishfind.docapi.repo.HttpEnvMapRepository;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * The map layers and lake attachments (1.46.0) come from the envmap service ({@code ENVMAP_URL}, e.g.
 * {@code http://<csnode-vpc-address>:8094}, no trailing path) in every profile: docapi has no envmap data of its own,
 * in memory or in SQL Server. Unset, docapi still starts and every {@code /api/v1/envmap/*} route answers 503.
 */
@Configuration
public class EnvMapConfig {

    @Bean
    public EnvMapClient envMapClient(
            @Value("${envmap.url:}") String url,
            @Value("${envmap.connect-timeout:2s}") Duration connectTimeout,
            @Value("${envmap.request-timeout:8s}") Duration requestTimeout,
            ObjectMapper objectMapper, CircuitBreakerRegistry breakers) {
        return new EnvMapClient(url, connectTimeout, requestTimeout, objectMapper, breakers.circuitBreaker("envmapBreaker"));
    }

    @Bean
    public EnvMapRepository envMapRepository(EnvMapClient envMapClient) {
        return new HttpEnvMapRepository(envMapClient);
    }
}
