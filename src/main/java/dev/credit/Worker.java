package dev.credit;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import java.util.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.client.RestClient;
import software.amazon.awssdk.services.sqs.SqsClient;

@Component
class Worker {
  static final Logger log = LoggerFactory.getLogger(Worker.class);
  final JdbcTemplate db;
  final TransactionTemplate tx;
  final RestClient http;
  final Rules rules;
  final StringRedisTemplate redis;
  final ObjectMapper json;
  final jakarta.validation.Validator validator;

  @Value("${RISK_URL:}")
  String risk;

  @Value("${mode}")
  String mode;

  @Value("${QUEUE_URL:}")
  String url;

  SqsClient sqs;

  Worker(
      JdbcTemplate db,
      TransactionTemplate tx,
      RestClient http,
      Rules rules,
      StringRedisTemplate redis,
      ObjectMapper json,
      jakarta.validation.Validator validator) {
    this.validator = validator;
    this.db = db;
    this.tx = tx;
    this.http = http;
    this.rules = rules;
    this.redis = redis;
    this.json = json;
  }

  @Scheduled(fixedDelayString = "${POLL_MS:100}")
  void poll() {
    if (!Set.of("all", "decision").contains(mode)) return;
    if (url.isEmpty()) {
      for (int i = 0; i < 80 && Boolean.TRUE.equals(tx.execute(s -> take(null))); i++) {}
      return;
    }
    if (sqs == null) sqs = SqsClient.create();
    for (int i = 0; i < 10 && Boolean.TRUE.equals(tx.execute(s -> publish())); i++) {}
    for (var m :
        sqs.receiveMessage(b -> b.queueUrl(url).maxNumberOfMessages(10).waitTimeSeconds(1))
            .messages()) {
      // Never acknowledge a failed transaction. Keep processing the rest of this batch.
      try {
        UUID id = UUID.fromString(m.body());
        tx.executeWithoutResult(s -> take(id));
        sqs.deleteMessage(b -> b.queueUrl(url).receiptHandle(m.receiptHandle()));
      } catch (RuntimeException failure) {
        log.warn("Delivery {} deferred: {}", m.messageId(), failure.getClass().getSimpleName());
      }
    }
  }

  boolean publish() {
    var ids =
        db.queryForList(
            "select id from events where state in ('READY','SENT') and due<=now() order by due"
                + " limit 1 for update skip locked",
            UUID.class);
    if (ids.isEmpty()) return false;
    UUID id = ids.getFirst();
    sqs.sendMessage(b -> b.queueUrl(url).messageBody(id.toString()));
    db.update("update events set state='SENT',due=now()+interval '2 minutes' where id=?", id);
    return true;
  }

  Policy policy(long version) {
    String key = "credit:policy:" + version;
    try {
      String value = redis.opsForValue().get(key);
      if (value != null) {
        var cached = json.readValue(value, Policy.class);
        if (cached != null
            && validator.validate(cached).isEmpty()
            && cached.reviewAt().compareTo(cached.rejectAt()) < 0) return cached;
        log.warn("Ignoring invalid cached policy version {}", version);
      }
    } catch (Exception ex) {
      log.warn("Policy cache unavailable");
    }
    var policy =
        db.queryForObject(
            "select * from policies where version=?",
            (r, i) ->
                new Policy(
                    r.getBigDecimal("minimum"),
                    r.getBigDecimal("ceiling"),
                    r.getBigDecimal("review_at"),
                    r.getBigDecimal("reject_at")),
            version);
    try {
      redis.opsForValue().set(key, json.writeValueAsString(policy), Duration.ofMinutes(10));
    } catch (Exception ex) {
      log.warn("Cache write failed");
    }
    return policy;
  }

  // A successful HTTP status does not guarantee a usable risk response.
  // Reject it before any inserts so the normal retry budget applies.
  static void validateResult(Result result) {
    String expected =
        switch (Objects.requireNonNull(result.outcome())) {
          case "APPROVED" -> "LOW";
          case "MANUAL_REVIEW" -> "MEDIUM";
          case "REJECTED" -> "HIGH";
          default -> throw new IllegalArgumentException("Unexpected decision");
        };
    if (!expected.equals(result.risk())
        || result.dti() == null
        || result.dti().signum() < 0
        || result.reasons() == null
        || !result.reasons().matches("[A-Z_]+(,[A-Z_]+)*")) {
      throw new IllegalArgumentException("Incomplete decision");
    }
  }

  boolean take(UUID message) {
    var rows =
        message == null
            ? db.queryForList(
                "select * from events where state='READY' and due<=now() order by due limit 1 for"
                    + " update skip locked")
            : db.queryForList(
                "select * from events where id=? and state='SENT' for update", message);
    if (rows.isEmpty()) return false;
    var e = rows.getFirst();
    Object id = e.get("id"), loan = e.get("loan");
    Profile p =
        db.queryForObject(
            "select * from profiles where loan=? and revision=?",
            (r, i) ->
                new Profile(
                    r.getBigDecimal("income"),
                    r.getBigDecimal("liabilities"),
                    r.getBigDecimal("obligations"),
                    r.getString("employment"),
                    r.getBigDecimal("amount"),
                    r.getInt("months")),
            loan,
            e.get("revision"));
    Result result;
    try {
      var input = new Check(p, policy((Long) e.get("policy")));
      result =
          risk.isEmpty()
              ? rules.evaluate(input)
              : Objects.requireNonNull(
                  http.post()
                      .uri(risk + "/internal/risk")
                      .body(input)
                      .retrieve()
                      .body(Result.class));
      validateResult(result);
    } catch (RuntimeException ex) {
      log.warn("Evaluation {} failed {}", id, ex.getClass().getSimpleName());
      int attempts = (Integer) e.get("attempts") + 1;
      boolean dead = attempts >= 3;
      db.update(
          "update events set state=?,attempts=?,due=now()+? * interval '1 second' where id=?",
          dead ? "DEAD" : "READY",
          attempts,
          1 << attempts,
          id);
      if (dead) db.update("update loans set status='FAILED' where id=?", loan);
      db.update(
          "insert into audit(loan,action) values(?,?)",
          loan,
          dead ? "FAILED" : "RETRY_" + attempts);
      return true;
    }
    db.update(
        "insert into evaluations values(?,?,?,?)",
        id,
        result.dti(),
        result.risk(),
        result.reasons());
    db.update(
        "insert into decisions(id,event,kind,outcome,reason) values(?,?,'AUTO',?,?)",
        UUID.randomUUID(),
        id,
        result.outcome(),
        result.reasons());
    db.update("update events set state='DONE' where id=?", id);
    db.update("update loans set status=? where id=?", result.outcome(), loan);
    db.update("insert into audit(loan,action) values(?,?)", loan, result.outcome());
    return true;
  }
}
