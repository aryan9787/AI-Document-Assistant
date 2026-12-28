package com.docassistant.config;

import java.util.List;

import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import com.docassistant.ratelimit.ClientIpResolver;
import com.docassistant.ratelimit.IpHasher;
import com.docassistant.ratelimit.RateLimitService;
import com.docassistant.session.SessionService;
import com.fasterxml.jackson.databind.ObjectMapper;

@Configuration
public class WebConfig {

    @Bean
    public FilterRegistrationBean<CorsFilter> corsFilterRegistration(AppProperties properties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(List.of(properties.getSecurity().getFrontendOrigin()));
        config.setAllowedMethods(List.of("GET", "POST", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Content-Type", "Accept", properties.getSession().getCsrfHeaderName()));
        config.setExposedHeaders(List.of("Retry-After", properties.getSession().getCsrfHeaderName()));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/api/**", config);

        FilterRegistrationBean<CorsFilter> registration = new FilterRegistrationBean<>(new CorsFilter(source));
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE);
        return registration;
    }

    @Bean
    public FilterRegistrationBean<ApiRequestFilter> apiRequestFilterRegistration(
            AppProperties properties,
            ClientIpResolver clientIpResolver,
            IpHasher ipHasher,
            RateLimitService rateLimitService,
            SessionService sessionService,
            ObjectMapper objectMapper
    ) {
        ApiRequestFilter filter = new ApiRequestFilter(
                properties,
                clientIpResolver,
                ipHasher,
                rateLimitService,
                sessionService,
                objectMapper
        );
        FilterRegistrationBean<ApiRequestFilter> registration = new FilterRegistrationBean<>(filter);
        registration.addUrlPatterns("/*");
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 10);
        return registration;
    }
}
