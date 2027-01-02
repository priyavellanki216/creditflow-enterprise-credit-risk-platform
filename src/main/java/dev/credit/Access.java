package dev.credit;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.persistence.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.time.*;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.http.*;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.*;
import org.springframework.security.web.*;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;

@Entity
@Table(name = "users")
class Account {
  @Id UUID id;
  String username, passwordHash, role;

  protected Account() {}

  Account(String name, String hash, String role) {
    id = UUID.randomUUID();
    username = name;
    passwordHash = hash;
    this.role = role;
  }
}

interface Accounts extends JpaRepository<Account, UUID> {
  Optional<Account> findByUsername(String name);
}

record Credentials(
    @NotNull @Pattern(regexp = "[a-z0-9_.-]{3,40}") String username,
    @NotNull @Size(min = 12, max = 64) @Pattern(regexp = "[ -~]+") String password) {}

@Configuration
class Access {
  @Bean
  SecretKeySpec key(@Value("${JWT_SECRET}") String secret) {
    if (secret.length() < 32) throw new IllegalArgumentException("Short JWT key");
    return new SecretKeySpec(
        secret.getBytes(java.nio.charset.StandardCharsets.UTF_8), "HmacSHA256");
  }

  @Bean
  JwtEncoder encoder(SecretKeySpec key) {
    return new NimbusJwtEncoder(new ImmutableSecret<>(key));
  }

  @Bean
  JwtDecoder decoder(SecretKeySpec key, Accounts accounts) {
    var decoder = NimbusJwtDecoder.withSecretKey(key).build();
    OAuth2TokenValidator<Jwt> activeRole =
        jwt -> {
          String subject = jwt.getSubject();
          if (subject != null && jwt.getExpiresAt() != null) {
            try {
              var account = accounts.findById(UUID.fromString(subject));
              if (account.isPresent() && account.get().role.equals(jwt.getClaimAsString("role")))
                return OAuth2TokenValidatorResult.success();
            } catch (IllegalArgumentException malformed) {
              /* reject invalid subjects */
            }
          }
          return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token"));
        };
    decoder.setJwtValidator(
        new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefault(), activeRole));
    return decoder;
  }

  @Bean
  SecurityFilterChain chain(
      HttpSecurity h, @Value("${mode}") String mode, @Value("${INTERNAL_KEY}") String key)
      throws Exception {
    var converter = new JwtAuthenticationConverter();
    var grants = new JwtGrantedAuthoritiesConverter();
    grants.setAuthoritiesClaimName("role");
    grants.setAuthorityPrefix("ROLE_");
    converter.setJwtGrantedAuthoritiesConverter(grants);
    return h.csrf(c -> c.disable())
        .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .addFilterBefore(
            new OncePerRequestFilter() {
              protected void doFilterInternal(
                  HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                  throws IOException, ServletException {
                String id = UUID.randomUUID().toString();
                res.setHeader("X-Correlation-Id", id);
                try (var ignored = MDC.putCloseable("correlationId", id)) {
                  chain.doFilter(req, res);
                  if (res.getStatus() >= 400)
                    LoggerFactory.getLogger(Access.class).warn("HTTP {}", res.getStatus());
                } catch (Exception e) {
                  LoggerFactory.getLogger(Access.class)
                      .error("Request failure {}", e.getClass().getSimpleName());
                  throw e;
                }
              }
            },
            UsernamePasswordAuthenticationFilter.class)
        .authorizeHttpRequests(
            a -> {
              a.requestMatchers("/actuator/health", "/error").permitAll();
              if (Set.of("risk", "profile", "all").contains(mode))
                a.requestMatchers(mode.equals("all") ? "/internal/**" : "/internal/" + mode)
                    .access(
                        (auth, ctx) ->
                            new org.springframework.security.authorization.AuthorizationDecision(
                                key.equals(ctx.getRequest().getHeader("X-Service-Key"))));
              if (mode.equals("api") || mode.equals("all")) {
                a.requestMatchers(
                        "/auth/register",
                        "/auth/login",
                        "/swagger-ui/**",
                        "/swagger-ui.html",
                        "/v3/api-docs/**")
                    .permitAll()
                    .requestMatchers(
                        HttpMethod.POST, "/api/policies", "/api/*/retry", "/api/export")
                    .hasRole("ADMIN")
                    .requestMatchers(HttpMethod.POST, "/api/*/review")
                    .hasAnyRole("ADMIN", "REVIEWER")
                    .requestMatchers("/api/import-issues", "/api/import-issues/**")
                    .hasRole("ADMIN")
                    .requestMatchers(
                        HttpMethod.POST, "/api/loans", "/api/imports/profile", "/api/credit-checks")
                    .hasAnyRole("ADMIN", "LOAN_OFFICER")
                    .requestMatchers(HttpMethod.PUT, "/api/**")
                    .hasAnyRole("ADMIN", "LOAN_OFFICER")
                    .requestMatchers(HttpMethod.GET, "/api/**")
                    .authenticated();
              }
              a.anyRequest().denyAll();
            })
        .oauth2ResourceServer(o -> o.jwt(j -> j.jwtAuthenticationConverter(converter)))
        .build();
  }
}

@RestController
class Auth {
  final Accounts accounts;
  final JwtEncoder encoder;
  final BCryptPasswordEncoder hash = new BCryptPasswordEncoder(12);
  final String dummy = hash.encode(UUID.randomUUID().toString());

  Auth(Accounts accounts, JwtEncoder encoder) {
    this.accounts = accounts;
    this.encoder = encoder;
  }

  @PostMapping("/auth/register")
  @org.springframework.transaction.annotation.Transactional
  Map<String, String> register(@RequestBody @Valid Credentials c) {
    accounts.saveAndFlush(new Account(c.username(), hash.encode(c.password()), "LOAN_OFFICER"));
    return Map.of("role", "LOAN_OFFICER");
  }

  @PostMapping("/auth/login")
  Map<String, String> login(@RequestBody @Valid Credentials c) {
    var user = accounts.findByUsername(c.username()).orElse(null);
    if (!hash.matches(c.password(), user == null ? dummy : user.passwordHash) || user == null)
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
    var now = Instant.now();
    var claims =
        JwtClaimsSet.builder()
            .subject(user.id.toString())
            .issuedAt(now)
            .expiresAt(now.plusSeconds(1800))
            .claim("role", user.role)
            .build();
    return Map.of(
        "token",
        encoder
            .encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue(),
        "role",
        user.role);
  }

  @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
  @ResponseStatus(HttpStatus.CONFLICT)
  void conflict() {}
}
