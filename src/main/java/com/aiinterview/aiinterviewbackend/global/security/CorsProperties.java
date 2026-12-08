package com.aiinterview.aiinterviewbackend.global.security;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** CORS 허용 Origin ({@code app.cors.allowed-origins}, 쉼표 구분). */
@ConfigurationProperties("app.cors")
public record CorsProperties(List<String> allowedOrigins) {}
