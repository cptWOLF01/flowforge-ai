package com.flowforge.auth;

import static com.flowforge.common.Data.*;

import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;

@Configuration
public class Security {

  @Value("${METRICS_TOKEN:}")
  String metricsToken;

  public static String hash(String value) {
    try {
      return HexFormat.of().formatHex(
        java.security.MessageDigest.getInstance("SHA-256").digest(
          value.getBytes(StandardCharsets.UTF_8)
        )
      );
    } catch (Exception e) {
      throw new IllegalStateException();
    }
  }

  @Bean
  SecurityFilterChain chain(
    HttpSecurity http,
    JdbcTemplate db,
    SharedLimits limits,
    org.springframework.core.env.Environment env
  ) throws Exception {
    return http
      .csrf(c -> c.disable())
      .sessionManagement(c ->
        c.sessionCreationPolicy(
          org.springframework.security.config.http.SessionCreationPolicy.STATELESS
        )
      )
      .addFilterBefore(
        new org.springframework.web.filter.OncePerRequestFilter() {
          protected void doFilterInternal(
            HttpServletRequest req,
            HttpServletResponse res,
            FilterChain chain
          ) throws java.io.IOException, ServletException {
            if (
              !Set.of("GET", "HEAD", "OPTIONS").contains(req.getMethod()) &&
              !req.getRequestURI().startsWith("/api/v1/hooks/") &&
              !"1".equals(req.getHeader("X-Forge"))
            ) {
              res.sendError(403);
              return;
            }
            String path = req.getRequestURI();
            if (
              env.matchesProfiles("worker") &&
              !env.matchesProfiles("api", "all") &&
              !path.startsWith("/actuator/")
            ) {
              res.sendError(404);
              return;
            }
            if (req.getContentLengthLong() > 524288) {
              res.sendError(413);
              return;
            }
            if ("POST".equals(req.getMethod())) {
              String client = req.getRemoteAddr();
              if (
                env.getProperty("TRUST_INGRESS", Boolean.class, false) &&
                req.getHeader("X-Real-IP") != null
              ) client = req.getHeader("X-Real-IP");
              boolean auth = path.startsWith("/api/v1/auth/");
              boolean hook = path.startsWith("/api/v1/hooks/");
              if (
                (auth &&
                  !limits.allow(
                    "auth",
                    client,
                    env.getProperty("AUTH_LIMIT", Integer.class, 40)
                  )) ||
                (hook &&
                  (!limits.allow("hook-ip", client, 600) ||
                    !limits.allow("hook-endpoint", path, 300)))
              ) {
                res.setHeader("Retry-After", "60");
                res.sendError(429);
                return;
              }
            }
            if (
              req.getRequestURI().equals("/actuator/prometheus") &&
              !metricsToken.isBlank() &&
              java.security.MessageDigest.isEqual(
                ("Bearer " + metricsToken.trim()).getBytes(
                  StandardCharsets.UTF_8
                ),
                String.valueOf(req.getHeader("Authorization")).getBytes(
                  StandardCharsets.UTF_8
                )
              )
            ) SecurityContextHolder.getContext().setAuthentication(
              new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                "metrics",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))
              )
            );
            if (req.getCookies() != null) for (Cookie c : req.getCookies())
              if (c.getName().equals("access")) {
                db.query(
                  "select owner, role from refresh_tokens join user_roles using(owner) where access_hash=? and expires>now() order by role limit 1",
                  rs -> {
                    SecurityContextHolder.getContext().setAuthentication(
                      new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        rs.getString(1),
                        null,
                        List.of(
                          new SimpleGrantedAuthority("ROLE_" + rs.getString(2))
                        )
                      )
                    );
                  },
                  hash(c.getValue())
                );
              }
            chain.doFilter(req, res);
          }
        },
        AnonymousAuthenticationFilter.class
      )
      .exceptionHandling(c ->
        c.authenticationEntryPoint((r, s, e) -> s.sendError(401))
      )
      .authorizeHttpRequests(c ->
        c
          .dispatcherTypeMatchers(DispatcherType.ERROR, DispatcherType.ASYNC)
          .permitAll()
          .requestMatchers(
            "/api/v1/auth/register",
            "/api/v1/auth/login",
            "/api/v1/auth/logout",
            "/api/v1/auth/refresh",
            "/api/v1/hooks/**",
            "/actuator/health"
          )
          .permitAll()
          .requestMatchers("/api/v1/admin/**", "/actuator/**")
          .hasRole("ADMIN")
          .anyRequest()
          .authenticated()
      )
      .build();
  }
}
