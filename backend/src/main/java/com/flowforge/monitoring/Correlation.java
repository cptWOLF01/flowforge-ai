package com.flowforge.monitoring;

import static com.flowforge.common.Data.*;

import java.util.*;
import org.springframework.stereotype.*;

@Component
public class Correlation
  extends org.springframework.web.filter.OncePerRequestFilter
{

  protected void doFilterInternal(
    jakarta.servlet.http.HttpServletRequest r,
    jakarta.servlet.http.HttpServletResponse res,
    jakarta.servlet.FilterChain chain
  ) throws jakarta.servlet.ServletException, java.io.IOException {
    String id = UUID.randomUUID().toString();
    res.setHeader("X-Correlation-ID", id);
    try (var ignored = org.slf4j.MDC.putCloseable("correlation", id)) {
      chain.doFilter(r, res);
    }
  }
}
