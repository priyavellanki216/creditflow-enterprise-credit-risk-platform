package dev.credit;

import jakarta.validation.Valid;
import jakarta.validation.Validator;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.util.*;
import org.slf4j.*;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

record ImportRequest(
    @NotNull @Pattern(regexp = "DEMO-[0-9]{4}") String reference,
    @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
    @Min(1) @Max(360) int months) {}

@RestController
@RequestMapping("/api")
class ProfileImport {
  private final ProfileSources sources;
  private final Validator validator;
  private final JdbcTemplate db;
  private static final Logger log = LoggerFactory.getLogger(ProfileImport.class);

  ProfileImport(ProfileSources sources, Validator validator, JdbcTemplate db) {
    this.sources = sources;
    this.validator = validator;
    this.db = db;
  }

  @PostMapping("/imports/profile")
  ResponseEntity<?> preview(@Valid @RequestBody ImportRequest request) {
    try {
      Profile p = sources.fetch(request);
      if (!validator.validate(p).isEmpty())
        throw new ImportFailure("MAPPING", "INVALID_PROFILE", 502);
      return ResponseEntity.ok()
          .cacheControl(org.springframework.http.CacheControl.noStore())
          .body(p);
    } catch (ImportFailure failure) {
      String trace = MDC.get("correlationId");
      if (trace == null) trace = UUID.randomUUID().toString();
      log.warn(
          "Profile import failed source={} code={} trace={}", failure.source, failure.code, trace);
      if (failure.status != 503)
        db.update(
            "insert into import_issues(trace,source,code) values(?,?,?)",
            UUID.fromString(trace),
            failure.source,
            failure.code);
      return ResponseEntity.status(failure.status)
          .body(Map.of("correlationId", trace, "source", failure.source, "code", failure.code));
    }
  }

  @GetMapping("/import-issues")
  List<Map<String, Object>> issues(@RequestParam(defaultValue = "false") boolean resolved) {
    return db.queryForList(
        "select trace,source,code,opened,resolved,resolved_by from import_issues where (resolved is"
            + " not null)=? order by opened desc limit 100",
        resolved);
  }

  @PostMapping("/import-issues/{trace}/resolve")
  ResponseEntity<Void> resolve(@PathVariable UUID trace, @AuthenticationPrincipal Jwt user) {
    if (db.update(
            "update import_issues set resolved=now(),resolved_by=? where trace=? and resolved is"
                + " null",
            Loans.actor(user),
            trace)
        == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    return ResponseEntity.noContent().build();
  }
}

class ImportFailure extends RuntimeException {
  final String source, code;
  final int status;

  ImportFailure(String source, String code, int status) {
    this.source = source;
    this.code = code;
    this.status = status;
  }
}
