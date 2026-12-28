package com.flowforge.auth;

import static com.flowforge.auth.Security.hash;
import static com.flowforge.common.Data.*;

import com.flowforge.user.*;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/auth")
@Transactional
public class Auth {

  final Accounts users;
  final JdbcTemplate db;
  final org.springframework.security.crypto.password.PasswordEncoder encoder =
    new org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder(12);

  @Value("${SECURE_COOKIES:true}")
  boolean secure;

  Auth(Accounts users, JdbcTemplate db) {
    this.users = users;
    this.db = db;
  }

  record Login(
    @Email @NotBlank @Size(max = 254) String email,
    @NotBlank @Size(min = 10, max = 72) String password
  ) {}

  @PostMapping({ "/register", "/login" })
  Object enter(
    @jakarta.validation.Valid @RequestBody Login body,
    jakarta.servlet.http.HttpServletRequest request,
    HttpServletResponse res
  ) {
    String email = body.email.trim().toLowerCase(Locale.ROOT);
    check(
      body.password.getBytes(StandardCharsets.UTF_8).length <= 72,
      "Password exceeds 72 bytes"
    );
    boolean register = request.getRequestURI().endsWith("register");
    Account a;
    if (register) {
      a = new Account();
      a.id = UUID.randomUUID();
      a.email = email;
      a.password = encoder.encode(body.password);
      users.saveAndFlush(a);
      db.update("insert into user_roles values(?,'USER')", a.id);
    } else {
      a = users.findByEmail(email).orElse(null);
      if (
        a == null || !encoder.matches(body.password, a.password)
      ) throw unauthorized();
    }
    return issue(a.id, res);
  }

  RuntimeException unauthorized() {
    return new org.springframework.web.server.ResponseStatusException(
      HttpStatus.UNAUTHORIZED,
      "Invalid login or expired session"
    );
  }

  void cookie(HttpServletResponse res, String name, String value, int seconds) {
    res.addHeader(
      "Set-Cookie",
      ResponseCookie.from(name, value)
        .path(name.equals("access") ? "/" : "/api/v1/auth")
        .sameSite("Strict")
        .httpOnly(true)
        .secure(secure)
        .maxAge(seconds)
        .build()
        .toString()
    );
  }

  Object issue(UUID id, HttpServletResponse res) {
    String access = UUID.randomUUID().toString(),
      refresh = UUID.randomUUID().toString();
    db.update(
      "insert into refresh_tokens values(?,?,?,now()+interval '15 minutes',now()+interval '7 days')",
      hash(access),
      hash(refresh),
      id
    );
    db.update(
      "insert into audit_logs(owner,action) values(?,'SESSION_CREATED')",
      id
    );
    cookie(res, "access", access, 900);
    cookie(res, "refresh", refresh, 604800);
    return profile(id);
  }

  Object profile(UUID id) {
    return db.queryForMap(
      "select email,role from users join user_roles on owner=id where id=? order by role limit 1",
      id
    );
  }

  @GetMapping("/me")
  Object me() {
    return profile(owner());
  }

  @PostMapping("/refresh")
  Object refresh(
    @CookieValue(defaultValue = "") String refresh,
    HttpServletResponse res
  ) {
    var ids = db.queryForList(
      "delete from refresh_tokens where refresh_hash=? and renewable>now() returning owner",
      UUID.class,
      hash(refresh)
    );
    if (ids.isEmpty()) throw unauthorized();
    return issue(ids.getFirst(), res);
  }

  record Password(
    @NotBlank String current,
    @NotBlank @Size(min = 10, max = 72) String replacement
  ) {}

  @PostMapping("/password")
  Object change(
    @jakarta.validation.Valid @RequestBody Password request,
    HttpServletResponse res
  ) {
    var account = users.findById(owner()).orElseThrow();
    check(
      encoder.matches(request.current(), account.password),
      "Current password is incorrect"
    );
    check(
      request.replacement().getBytes(StandardCharsets.UTF_8).length <= 72,
      "Password exceeds 72 bytes"
    );
    account.password = encoder.encode(request.replacement());
    users.saveAndFlush(account);
    db.update("delete from refresh_tokens where owner=?", owner());
    db.update(
      "insert into audit_logs(owner,action) values(?,'PASSWORD_CHANGED')",
      owner()
    );
    return issue(owner(), res);
  }

  @PostMapping("/logout")
  void logout(
    @CookieValue(defaultValue = "") String refresh,
    HttpServletResponse res
  ) {
    db.update("delete from refresh_tokens where refresh_hash=?", hash(refresh));
    cookie(res, "refresh", "", 0);
    cookie(res, "access", "", 0);
  }
}
