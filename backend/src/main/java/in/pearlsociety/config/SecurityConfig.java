package in.pearlsociety.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.auth.JwtAuthFilter;
import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
public class SecurityConfig {
        @Bean
        SecurityFilterChain securityFilterChain(HttpSecurity http, JwtAuthFilter jwtAuthFilter,
                        ObjectMapper objectMapper) throws Exception {
                return http.csrf(csrf -> csrf.disable()).cors(Customizer.withDefaults())
                                .sessionManagement(session -> session
                                                .sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                                .exceptionHandling(ex -> ex
                                                .authenticationEntryPoint((request, response, authException) -> {
                                                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                                                        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                                                        objectMapper.writeValue(response.getOutputStream(),
                                                                        ApiResponse.error("UNAUTHENTICATED",
                                                                                        "Authentication required",
                                                                                        request.getHeader(
                                                                                                        "X-Request-Id")));
                                                })
                                                .accessDeniedHandler((request, response, accessDeniedException) -> {
                                                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                                                        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                                                        objectMapper.writeValue(response.getOutputStream(),
                                                                        ApiResponse.error("FORBIDDEN", "Access denied",
                                                                                        request.getHeader(
                                                                                                        "X-Request-Id")));
                                                }))
                                .authorizeHttpRequests(auth -> auth
                                                .requestMatchers("/api/v1/auth/signup", "/api/v1/auth/resident/signup",
                                                                "/api/v1/auth/resident/login",
                                                                "/api/v1/auth/resident/forgot-password",
                                                                "/api/v1/auth/resident/reset-password",
                                                                "/api/v1/auth/otp/**", "/api/v1/auth/admin/login",
                                                                "/api/v1/auth/admin/forgot-password",
                                                                "/api/v1/auth/admin/reset-password",
                                                                "/api/v1/auth/refresh", "/api/v1/auth/logout",
                                                                "/api/v1/public/societies/**",
                                                                "/api/v1/public/society-registration/**",
                                                                "/api/v1/operator/society-invitations/**",
                                                                "/api/v1/health", "/api/v1/health/ready",
                                                                "/api/v1/api-docs/**", "/api/v1/swagger-ui/**",
                                                                "/api/v1/swagger-ui.html",
                                                                "/actuator/health/**", "/error")
                                                .permitAll()
                                                .anyRequest().authenticated())
                                .addFilterBefore(jwtAuthFilter, UsernamePasswordAuthenticationFilter.class).build();
        }
}
