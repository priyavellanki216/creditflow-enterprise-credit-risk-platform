package dev.credit;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;
import software.amazon.awssdk.services.s3.S3Client;

record Review(
    @NotNull @Pattern(regexp = "APPROVED|REJECTED") String outcome,
    @NotNull @Pattern(regexp = "VERIFIED|UNVERIFIED|EXCEPTION") String reason) {}

@RestController
@RequestMapping("/api")
class Loans {
  final JdbcTemplate db;
  final RestClient http;

  final ObjectMapper json;

  @Value("${PROFILE_URL:}")
  String profileUrl;

  @Value("${AUDIT_BUCKET:}")
  String bucket;

  Loans(JdbcTemplate db, RestClient http, ObjectMapper json) {
    this.db = db;
    this.http = http;

    this.json = json;
  }

  static UUID actor(Jwt user) {
    return UUID.fromString(user.getSubject());
  }

  static boolean personal(Jwt user) {
    return "LOAN_OFFICER".equals(user.getClaimAsString("role"));
  }

  void audit(UUID loan, Jwt user, String action) {
    db.update("insert into audit(loan,actor,action) values(?,?,?)", loan, actor(user), action);
  }

  static ResponseStatusException conflict() {
    return new ResponseStatusException(HttpStatus.CONFLICT);
  }

  static ResponseStatusException missing() {
    return new ResponseStatusException(HttpStatus.NOT_FOUND);
  }

  @GetMapping("/policies")
  List<Map<String, Object>> policies() {
    return db.queryForList("select * from policies order by version desc limit 50");
  }

  @PostMapping("/policies")
  @Transactional
  void change(@RequestBody @Valid Policy p, @AuthenticationPrincipal Jwt user) {
    if (p.reviewAt().compareTo(p.rejectAt()) >= 0)
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    Long v =
        db.queryForObject(
            "insert into policies(minimum,ceiling,review_at,reject_at) values(?,?,?,?) returning"
                + " version",
            Long.class,
            p.minimum(),
            p.ceiling(),
            p.reviewAt(),
            p.rejectAt());
    audit(null, user, "POLICY_" + v);
  }

  @GetMapping("/loans")
  List<Map<String, Object>> list(
      @RequestParam(defaultValue = "") String status,
      @RequestParam(defaultValue = "0") int page,
      @AuthenticationPrincipal Jwt user) {
    if (page < 0 || page > 1000000) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    return db.queryForList(
        "select id,status,revision,created from loans where (? or owner_id=?) and (?='' or"
            + " status=?) order by created desc,id limit 50 offset ?",
        !personal(user),
        actor(user),
        status,
        status,
        page * 50);
  }

  @PostMapping("/loans")
  @Transactional
  Map<String, UUID> create(
      @RequestBody @Valid Profile p,
      @RequestHeader("Idempotency-Key") String key,
      @AuthenticationPrincipal Jwt user) {
    if (!key.matches("[a-zA-Z0-9_-]{8,100}"))
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
    UUID id = UUID.randomUUID();
    String fp;
    try {
      fp =
          HexFormat.of()
              .formatHex(
                  java.security.MessageDigest.getInstance("SHA-256")
                      .digest(json.writeValueAsBytes(p)));
    } catch (Exception e) {
      throw new IllegalStateException(e);
    }
    if (db.update(
            "insert into loans(id,owner_id,request_key,fingerprint,status) values(?,?,?,?,'QUEUED')"
                + " on conflict(owner_id,request_key) do nothing",
            id,
            actor(user),
            key,
            fp)
        == 0) {
      var old =
          db.queryForMap(
              "select id,fingerprint from loans where owner_id=? and request_key=?",
              actor(user),
              key);
      if (!fp.equals(old.get("fingerprint"))) throw conflict();
      return Map.of("id", (UUID) old.get("id"));
    }
    enqueue(id, 1, p, user);
    return Map.of("id", id);
  }

  void enqueue(UUID id, int revision, Profile p, Jwt user) {
    if (!profileUrl.isEmpty())
      http.post().uri(profileUrl + "/internal/profile").body(p).retrieve().toBodilessEntity();
    db.update(
        "insert into profiles values(?,?,?,?,?,?,?,?)",
        id,
        revision,
        p.income(),
        p.liabilities(),
        p.obligations(),
        p.employment(),
        p.amount(),
        p.months());
    db.update(
        "insert into events(id,loan,revision,policy) select ?,?,?,max(version) from policies",
        UUID.randomUUID(),
        id,
        revision);
    audit(id, user, "QUEUED_" + revision);
  }

  Map<String, Object> find(UUID id, Jwt user, boolean lock) {
    var rows =
        db.queryForList(
            "select id,status,revision,created from loans where id=? and (? or owner_id=?)"
                + (lock ? " for update" : ""),
            id,
            !personal(user),
            actor(user));
    if (rows.isEmpty()) throw missing();
    return rows.getFirst();
  }

  @PutMapping("/loans/{id}")
  @Transactional
  void update(
      @PathVariable UUID id,
      @RequestParam int revision,
      @RequestBody @Valid Profile p,
      @AuthenticationPrincipal Jwt user) {
    var loan = find(id, user, true);
    if (!loan.get("revision").equals(revision)
        || !Set.of("MANUAL_REVIEW", "REJECTED").contains(loan.get("status"))) throw conflict();
    db.update("update loans set revision=revision+1,status='QUEUED' where id=?", id);
    enqueue(id, revision + 1, p, user);
  }

  @GetMapping("/loans/{id}")
  @Transactional(
      isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ,
      readOnly = true)
  Map<String, Object> details(@PathVariable UUID id, @AuthenticationPrincipal Jwt user) {
    var loan = find(id, user, false);
    loan.put(
        "profile",
        db.queryForMap(
            "select income,liabilities,obligations,employment,amount,months from profiles where"
                + " loan=? and revision=?",
            id,
            loan.get("revision")));
    loan.put(
        "history",
        db.queryForList("select action,recorded from audit where loan=? order by audit.id", id));
    loan.put(
        "processing",
        db.queryForMap(
            "select state,attempts,policy from events where loan=? and revision=?",
            id,
            loan.get("revision")));
    loan.put(
        "decisions",
        db.queryForList(
            """
select d.id,e.loan,e.revision,e.policy,e.state,d.kind,d.outcome,d.reason,d.evaluated,r.risk,r.dti,r.reasons
from events e join evaluations r on r.event=e.id join decisions d on d.event=e.id
where e.loan=? order by e.revision desc,d.kind desc
""",
            id));
    return loan;
  }

  @PostMapping("/{id}/review")
  @Transactional
  void review(
      @PathVariable UUID id,
      @RequestParam int revision,
      @RequestBody @Valid Review r,
      @AuthenticationPrincipal Jwt user) {
    var loan = find(id, user, true);
    if (!loan.get("revision").equals(revision) || !"MANUAL_REVIEW".equals(loan.get("status")))
      throw conflict();
    db.update(
        "insert into decisions(id,event,kind,outcome,reason,actor) select ?,id,'MANUAL',?,?,? from"
            + " events where loan=? and revision=?",
        UUID.randomUUID(),
        r.outcome(),
        r.reason(),
        actor(user),
        id,
        revision);
    db.update("update loans set status=? where id=?", r.outcome(), id);
    audit(id, user, "REVIEW_" + r.outcome());
  }

  @PostMapping("/{id}/retry")
  @Transactional
  void retry(@PathVariable UUID id, @AuthenticationPrincipal Jwt user) {
    var loan = find(id, user, true);
    if (!"FAILED".equals(loan.get("status"))) throw conflict();
    db.update(
        "update events set state='READY',attempts=0,due=now() where loan=? and revision=?",
        id,
        loan.get("revision"));
    db.update("update loans set status='QUEUED' where id=?", id);
    audit(id, user, "REQUEUED");
  }

  @PostMapping("/export")
  Map<String, String> export(@AuthenticationPrincipal Jwt user) throws Exception {
    if (bucket.isBlank()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
    String path = "audit/" + UUID.randomUUID() + ".json";
    try (var s3 = S3Client.create()) {
      s3.putObject(
          b -> b.bucket(bucket).key(path),
          software.amazon.awssdk.core.sync.RequestBody.fromBytes(
              json.writeValueAsBytes(
                  db.queryForList("select * from audit order by id desc limit 10000"))));
    }
    audit(null, user, "EXPORT_" + path);
    return Map.of("key", path);
  }
}
