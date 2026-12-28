package com.aiinterview.aiinterviewbackend.global.security;

import com.aiinterview.aiinterviewbackend.auth.jwt.AccessTokenIssuer;
import com.aiinterview.aiinterviewbackend.auth.oauth2.OAuth2LoginFailureHandler;
import com.aiinterview.aiinterviewbackend.auth.oauth2.OAuth2LoginSuccessHandler;
import com.aiinterview.aiinterviewbackend.global.trace.TraceIdFilter;
import jakarta.servlet.DispatcherType;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * 인증·인가 설정.
 *
 * <ul>
 *   <li>API 인증: {@code Authorization: Bearer <JWT>} (Resource Server). 서버 세션을 사용하지 않는다.
 *   <li>Google 로그인: {@code /oauth2/authorization/google} → 콜백 → 일회용 코드 리다이렉트
 *   <li>인증/인가 실패: 공통 에러 응답(JSON) 401/403
 * </ul>
 */
@Configuration
@RequiredArgsConstructor
public class SecurityConfig {

    private static final String[] PUBLIC_ENDPOINTS = {
        "/api/v1/auth/**",
        "/oauth2/authorization/**",
        "/login/oauth2/code/**",
        "/.well-known/jwks.json",
        "/actuator/health/**",
        "/error"
    };

    private final JsonAuthenticationEntryPoint authenticationEntryPoint;
    private final JsonAccessDeniedHandler accessDeniedHandler;
    private final OAuth2LoginSuccessHandler oauth2LoginSuccessHandler;
    private final OAuth2LoginFailureHandler oauth2LoginFailureHandler;

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http.csrf(AbstractHttpConfigurer::disable)
                .cors(cors -> {})
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                // SecurityContext를 세션에 저장하지 않는다. (OAuth2 인가 요청 상태 보관에만 세션이 잠깐 쓰인다)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // SSE 등 비동기 응답이 끝날 때의 재디스패치(ASYNC)와 오류 페이지(ERROR)는 최초 요청에서 이미 인가했으므로 허용한다.
                // 인증 정보는 요청 속성으로 이어지지만, 재디스패치가 인가 규칙 변경에 영향받지 않도록 명시한다.
                .authorizeHttpRequests(auth -> auth.dispatcherTypeMatchers(DispatcherType.ASYNC, DispatcherType.ERROR)
                        .permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**")
                        .permitAll()
                        .requestMatchers(PUBLIC_ENDPOINTS)
                        .permitAll()
                        // 클러스터 내부용 (설계 문서 3-2의 4장). Ingress에 열지 않는다. 다른 /internal 경로는 인증이 필요하다.
                        .requestMatchers(HttpMethod.GET, "/internal/v1/users/*/contact")
                        .permitAll()
                        .requestMatchers("/api/v1/admin/**")
                        .hasRole("ADMIN")
                        .anyRequest()
                        .authenticated())
                .oauth2Login(oauth2 ->
                        oauth2.successHandler(oauth2LoginSuccessHandler).failureHandler(oauth2LoginFailureHandler))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter()))
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler))
                // oauth2Login의 기본 로그인 페이지 리다이렉트 대신 JSON 401/403으로 응답한다.
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(authenticationEntryPoint)
                        .accessDeniedHandler(accessDeniedHandler));
        return http.build();
    }

    /** JWT의 {@code role} 클레임(예: ROLE_USER)을 그대로 권한으로 사용한다. */
    private JwtAuthenticationConverter jwtAuthenticationConverter() {
        JwtGrantedAuthoritiesConverter authorities = new JwtGrantedAuthoritiesConverter();
        authorities.setAuthoritiesClaimName(AccessTokenIssuer.ROLE_CLAIM);
        authorities.setAuthorityPrefix("");
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(authorities);
        return converter;
    }

    @Bean
    CorsConfigurationSource corsConfigurationSource(CorsProperties properties) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(properties.allowedOrigins());
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of("Authorization", "Content-Type", TraceIdFilter.HEADER));
        // Retry-After: 인증 코드 재발송까지 남은 초 (설계 문서 3-2의 1-6)
        config.setExposedHeaders(List.of(TraceIdFilter.HEADER, HttpHeaders.RETRY_AFTER));
        config.setMaxAge(3600L);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    /** BCrypt 기본, 저장 값에 {@code {bcrypt}} 접두사가 붙어 이후 알고리즘 교체가 가능하다. */
    @Bean
    PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }
}
