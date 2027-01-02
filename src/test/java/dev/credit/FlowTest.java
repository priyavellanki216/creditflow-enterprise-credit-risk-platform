package dev.credit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.*;

@SpringBootTest(
    properties = {
      "mode=api",
      "credit.provider.url=",
      "spring.data.redis.port=1",
      "logging.level.dev.credit=WARN"
    })
@AutoConfigureMockMvc
class FlowTest {
  static PostgreSQLContainer<?> pg;

  @DynamicPropertySource
  static void config(DynamicPropertyRegistry r) {
    String root = DemoSources.start();
    r.add("INCOME_URL", () -> root + "/income");
    r.add("DEBT_URL", () -> root + "/debt");
    r.add("JWT_SECRET", () -> UUID.randomUUID().toString());
    r.add("INTERNAL_KEY", () -> UUID.randomUUID().toString());
    if (System.getenv("TEST_DB_URL") == null) {
      pg = new PostgreSQLContainer<>("postgres:17.5");
      pg.start();
      r.add("spring.datasource.url", pg::getJdbcUrl);
      r.add("spring.datasource.username", pg::getUsername);
      r.add("spring.datasource.password", pg::getPassword);
    } else r.add("spring.datasource.url", () -> System.getenv("TEST_DB_URL"));
  }

  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired Worker worker;
  @Autowired Loans api;
  @Autowired ObjectMapper json;
  @Autowired TransactionTemplate tx;
  String token;
  static final String body =
      """
{"income":5000,"liabilities":950,"obligations":100,"employment":"SALARIED","amount":24000,"months":24}
""";

  String login(String name, String role) throws Exception {
    String input =
        json.writeValueAsString(Map.of("username", name, "password", UUID.randomUUID().toString()));
    mvc.perform(post("/auth/register").contentType("application/json").content(input))
        .andExpect(status().isOk());
    db.update("update users set role=? where username=?", role, name);
    return "Bearer "
        + json.readTree(
                mvc.perform(post("/auth/login").contentType("application/json").content(input))
                    .andExpect(status().isOk())
                    .andReturn()
                    .getResponse()
                    .getContentAsString())
            .get("token")
            .asText();
  }

  @BeforeEach
  void reset() throws Exception {
    if (!db.queryForObject("select current_database()", String.class).equals("tests") && pg == null)
      throw new IllegalStateException("Use disposable database tests");
    db.execute("truncate users,loans cascade");
    db.execute("delete from policies where version>1");
    worker.risk = "";
    org.springframework.test.util.AopTestUtils.<Loans>getUltimateTargetObject(api).profileUrl = "";
    token = login("officer", "LOAN_OFFICER");
  }

  ResultActions send(String input) throws Exception {
    return mvc.perform(
        post("/api/loans")
            .header("Authorization", token)
            .header("Idempotency-Key", "abcdefgh")
            .contentType("application/json")
            .content(input));
  }

  String create() throws Exception {
    return json.readTree(
            send(body).andExpect(status().isOk()).andReturn().getResponse().getContentAsString())
        .get("id")
        .asText();
  }

  boolean process() {
    return tx.execute(s -> worker.take(null));
  }

  @Test
  void lifecycle() throws Exception {
    String id = create();
    assertEquals(id, create());
    send(body.replace("950", "951")).andExpect(status().isConflict());
    assertTrue(process());
    assertFalse(process());
    mvc.perform(get("/api/loans/" + id).header("Authorization", token))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.decisions[0].outcome").value("MANUAL_REVIEW"))
        .andExpect(jsonPath("$.processing.state").value("DONE"));
    String path = "/api/" + id + "/review?revision=1";
    String input = "{\"outcome\":\"APPROVED\",\"reason\":\"VERIFIED\"}";
    mvc.perform(
            post(path)
                .header("Authorization", token)
                .contentType("application/json")
                .content(input))
        .andExpect(status().isForbidden());
    String reviewer = login("reviewer", "REVIEWER");
    for (int code : new int[] {200, 409})
      mvc.perform(
              post(path)
                  .header("Authorization", reviewer)
                  .contentType("application/json")
                  .content(input))
          .andExpect(status().is(code));
    assertEquals(2, db.queryForObject("select count(*) from decisions", Integer.class));
    assertEquals("APPROVED", db.queryForObject("select status from loans", String.class));
  }

  @Test
  void validation() throws Exception {
    for (String input :
        List.of(
            "{}",
            body.replace("5000", "0"),
            body.replace("950", "-1"),
            body.replace("SALARIED", "UNKNOWN"),
            body.replace("24000", "1.123"))) send(input).andExpect(status().isBadRequest());
    assertEquals(0, db.queryForObject("select count(*) from events", Integer.class));
  }

  @Test
  void protection() throws Exception {
    mvc.perform(get("/api/loans")).andExpect(status().isUnauthorized());
    mvc.perform(get("/api/loans").header("Authorization", "Bearer invalid"))
        .andExpect(status().isUnauthorized());
    String id = create();
    String other = login("other", "LOAN_OFFICER");
    mvc.perform(get("/api/loans/" + id).header("Authorization", other))
        .andExpect(status().isNotFound());
    mvc.perform(post("/api/policies").header("Authorization", token))
        .andExpect(status().isForbidden());
  }

  @Test
  void rollback() throws Exception {
    org.springframework.test.util.AopTestUtils.<Loans>getUltimateTargetObject(api).profileUrl =
        "http://127.0.0.1:1";
    send(body).andExpect(status().isServiceUnavailable());
    assertEquals(0, db.queryForObject("select count(*) from loans", Integer.class));
  }

  @Test
  void failures() throws Exception {
    String id = create();
    worker.risk = "http://127.0.0.1:1";
    for (int i = 1; i <= 3; i++) {
      db.update("update events set due=now()");
      assertTrue(process());
      assertEquals(i, db.queryForObject("select attempts from events", Integer.class));
    }
    assertFalse(process());
    assertEquals("DEAD", db.queryForObject("select state from events", String.class));
    String admin = login("manager", "ADMIN");
    mvc.perform(post("/api/" + id + "/retry").header("Authorization", admin))
        .andExpect(status().isOk());
    worker.risk = "";
    assertTrue(process());
    assertEquals(1, db.queryForObject("select count(*) from decisions", Integer.class));
  }

  @Test
  void reviseAndPinPolicy() throws Exception {
    String id = create();
    String admin = login("admin", "ADMIN");
    String updated = "{\"minimum\":6000,\"ceiling\":100000,\"reviewAt\":35,\"rejectAt\":50}";
    mvc.perform(
            post("/api/policies")
                .header("Authorization", admin)
                .contentType("application/json")
                .content(updated))
        .andExpect(status().isOk());
    mvc.perform(get("/api/policies").header("Authorization", admin))
        .andExpect(jsonPath("$[0].minimum").value(6000));
    assertTrue(process());
    mvc.perform(get("/api/loans?status=MANUAL_REVIEW").header("Authorization", token))
        .andExpect(jsonPath("$[0].id").value(id));
    for (int code : new int[] {200, 409})
      mvc.perform(
              put("/api/loans/" + id + "?revision=1")
                  .header("Authorization", token)
                  .contentType("application/json")
                  .content(body))
          .andExpect(status().is(code));
    assertTrue(process());
    mvc.perform(get("/api/loans/" + id).header("Authorization", token))
        .andExpect(jsonPath("$.status").value("REJECTED"))
        .andExpect(jsonPath("$.decisions.length()").value(2));
  }

  @Test
  void sqsDuplicateDelivery() throws Exception {
    create();
    worker.sqs = org.mockito.Mockito.mock(software.amazon.awssdk.services.sqs.SqsClient.class);
    worker.url = "https://example.invalid/queue";
    try {
      assertTrue(tx.execute(s -> worker.publish()).booleanValue());
      UUID id = db.queryForObject("select id from events", UUID.class);
      assertTrue(tx.execute(s -> worker.take(id)).booleanValue());
      assertFalse(tx.execute(s -> worker.take(id)).booleanValue());
    } finally {
      worker.url = "";
      worker.sqs = null;
    }
  }

  @Test
  void revokedRoleAndRemovedAccountInvalidateTokens() throws Exception {
    String user = login("manager", "ADMIN");
    db.update("update users set role='LOAN_OFFICER' where username='manager'");
    mvc.perform(get("/api/loans").header("Authorization", user))
        .andExpect(status().isUnauthorized());
    db.update("delete from users where username='officer'");
    mvc.perform(get("/api/loans").header("Authorization", token))
        .andExpect(status().isUnauthorized());
  }

  @Test
  void simultaneousRequestsShareOneRevisionAndOneReview() throws Exception {
    try (var pool = java.util.concurrent.Executors.newFixedThreadPool(4)) {
      var barrier = new java.util.concurrent.CyclicBarrier(4);
      java.util.concurrent.Callable<String> submit =
          () -> {
            barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return create();
          };
      var ids = new HashSet<String>();
      for (var result : pool.invokeAll(Collections.nCopies(4, submit))) ids.add(result.get());
      assertEquals(1, ids.size());
      assertTrue(process());
      assertFalse(process());
      String reviewer = login("checker", "REVIEWER");
      var pair = new java.util.concurrent.CyclicBarrier(2);
      java.util.concurrent.Callable<Integer> review =
          () -> {
            pair.await(10, java.util.concurrent.TimeUnit.SECONDS);
            return mvc.perform(
                    post("/api/" + ids.iterator().next() + "/review?revision=1")
                        .header("Authorization", reviewer)
                        .contentType("application/json")
                        .content(
                            json.writeValueAsString(
                                Map.of("reason", "VERIFIED", "outcome", "APPROVED"))))
                .andReturn()
                .getResponse()
                .getStatus();
          };
      var statuses = new ArrayList<Integer>();
      for (var result : pool.invokeAll(List.of(review, review))) statuses.add(result.get());
      Collections.sort(statuses);
      assertEquals(List.of(200, 409), statuses);
      assertEquals(1, db.queryForObject("select count(*) from events", Integer.class));
      assertEquals(
          1,
          db.queryForObject("select count(*) from decisions where kind='MANUAL'", Integer.class));
    }
  }

  @Test
  void invalidPolicyAndInvalidKeyLeaveNoWrites() throws Exception {
    mvc.perform(
            post("/api/loans")
                .header("Authorization", token)
                .header("Idempotency-Key", "short")
                .contentType("application/json")
                .content(body))
        .andExpect(status().isBadRequest());
    String admin = login("manager", "ADMIN");
    mvc.perform(
            post("/api/policies")
                .header("Authorization", admin)
                .contentType("application/json")
                .content(
                    json.writeValueAsString(
                        Map.of("minimum", 1, "ceiling", 9999, "reviewAt", 50, "rejectAt", 50))))
        .andExpect(status().isBadRequest());
    assertEquals(1, db.queryForObject("select count(*) from policies", Integer.class));
    assertEquals(0, db.queryForObject("select count(*) from loans", Integer.class));
  }

  Worker isolatedWorker() {
    Worker copy =
        new Worker(db, tx, worker.http, worker.rules, worker.redis, json, worker.validator);
    copy.mode = "decision";
    copy.url = "";
    copy.risk = "";
    return copy;
  }

  @Test
  void badDeliveryIsNotAcknowledgedAndDoesNotBlockNextMessage() throws Exception {
    create();
    Worker copy = isolatedWorker();
    copy.sqs = mock(SqsClient.class);
    copy.url = "https://example.invalid/work";
    String id = db.queryForObject("select id::text from events", String.class);
    var poison = Message.builder().body("not-a-uuid").receiptHandle("bad").build();
    var good = Message.builder().body(id).receiptHandle("good").build();
    when(copy.sqs.receiveMessage(
            org.mockito.ArgumentMatchers.<Consumer<ReceiveMessageRequest.Builder>>any()))
        .thenReturn(ReceiveMessageResponse.builder().messages(poison, good).build());
    var acknowledgments = new ArrayList<String>();
    when(copy.sqs.deleteMessage(
            org.mockito.ArgumentMatchers.<Consumer<DeleteMessageRequest.Builder>>any()))
        .thenAnswer(
            call -> {
              Consumer<DeleteMessageRequest.Builder> configure = call.getArgument(0);
              var builder = DeleteMessageRequest.builder();
              configure.accept(builder);
              acknowledgments.add(builder.build().receiptHandle());
              return DeleteMessageResponse.builder().build();
            });
    copy.poll();
    assertEquals(List.of("good"), acknowledgments);
    assertEquals("DONE", db.queryForObject("select state from events", String.class));
    assertEquals(1, db.queryForObject("select count(*) from decisions", Integer.class));
  }

  @Test
  void malformedRiskReplyRetriesBeforeWritingAnyDecision() throws Exception {
    create();
    var server =
        com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/internal/risk",
        exchange -> {
          try (exchange) {
            exchange.getRequestBody().readAllBytes();
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, 2);
            exchange.getResponseBody().write(new byte[] {123, 125});
          }
        });
    server.start();
    try {
      var copy = isolatedWorker();
      copy.risk = "http://127.0.0.1:" + server.getAddress().getPort();
      copy.poll();
      assertEquals(1, db.queryForObject("select attempts from events", Integer.class));
      assertEquals("READY", db.queryForObject("select state from events", String.class));
      assertEquals(0, db.queryForObject("select count(*) from evaluations", Integer.class));
      assertEquals(0, db.queryForObject("select count(*) from decisions", Integer.class));
    } finally {
      server.stop(0);
    }
  }

  @Test
  void cacheRejectsReversedThresholdsAndRepairsFromDatabase() throws Exception {
    var cache = mock(org.springframework.data.redis.core.StringRedisTemplate.class);
    @SuppressWarnings("unchecked")
    org.springframework.data.redis.core.ValueOperations<String, String> values =
        mock(org.springframework.data.redis.core.ValueOperations.class);
    when(cache.opsForValue()).thenReturn(values);
    String bad =
        json.writeValueAsString(Map.of("minimum", 1, "ceiling", 2, "reviewAt", 60, "rejectAt", 40));
    when(values.get("credit:policy:1")).thenReturn(bad);
    var isolated = new Worker(db, tx, worker.http, worker.rules, cache, json, worker.validator);
    var policy = isolated.policy(1);
    assertEquals(35, policy.reviewAt().intValueExact());
    verify(values)
        .set("credit:policy:1", json.writeValueAsString(policy), java.time.Duration.ofMinutes(10));
    when(values.get("credit:policy:1")).thenReturn(json.writeValueAsString(policy));
    assertEquals(policy, isolated.policy(1));
    verify(values, times(2)).get("credit:policy:1");
  }

  @AfterAll
  static void stopDemo() {
    DemoSources.server.stop(0);
  }

  ResultActions preview(String bearer, String ref) throws Exception {
    return mvc.perform(
        post("/api/imports/profile")
            .header("Authorization", bearer)
            .contentType("application/json")
            .content(
                json.writeValueAsBytes(Map.of("reference", ref, "amount", 24000, "months", 24))));
  }

  @Test
  void previewThenSubmit() throws Exception {
    var response =
        preview(token, "DEMO-0001")
            .andExpect(status().isOk())
            .andExpect(content().json(body, true))
            .andReturn()
            .getResponse()
            .getContentAsString();
    assertEquals(0, db.queryForObject("select count(*) from loans", Integer.class));
    send(response).andExpect(status().isOk());
    send(response).andExpect(status().isOk());
    assertEquals(1, db.queryForObject("select count(*) from loans", Integer.class));
    assertTrue(process());
    assertEquals("MANUAL_REVIEW", db.queryForObject("select status from loans", String.class));
  }

  @Test
  void restrictImport() throws Exception {
    preview(token, "../bad").andExpect(status().isBadRequest());
    preview(login("reader", "REVIEWER"), "DEMO-0001").andExpect(status().isForbidden());
    mvc.perform(get("/api/import-issues").header("Authorization", token))
        .andExpect(status().isForbidden());
  }

  @Test
  void resolveByTrace() throws Exception {
    var result =
        preview(token, "DEMO-0009")
            .andExpect(status().isBadGateway())
            .andExpect(jsonPath("$.code").value("PROVIDER_FAULT"))
            .andReturn()
            .getResponse();
    String trace = result.getHeader("X-Correlation-Id");
    assertEquals(trace, json.readTree(result.getContentAsString()).get("correlationId").asText());
    assertFalse(result.getContentAsString().contains("private"));
    String admin = login("support", "ADMIN");
    String path = "/api/import-issues/" + trace + "/resolve";
    mvc.perform(get("/api/import-issues").header("Authorization", admin))
        .andExpect(jsonPath("$[0].trace").value(trace));
    mvc.perform(post(path).header("Authorization", token)).andExpect(status().isForbidden());
    mvc.perform(post(path).header("Authorization", admin)).andExpect(status().isNoContent());
    mvc.perform(post(path).header("Authorization", admin)).andExpect(status().isNotFound());
    mvc.perform(get("/api/import-issues?resolved=true").header("Authorization", admin))
        .andExpect(jsonPath("$[0].trace").value(trace));
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.CsvSource({
    "0002,INVALID_INCOME",
    "0003,INVALID_INCOME",
    "0004,INVALID_PROFILE",
    "0005,RESPONSE_LIMIT",
    "0006,INVALID_INCOME",
    "0007,INVALID_INCOME",
    "0008,UPSTREAM_HTTP_503",
    "0010,INVALID_DEBT",
    "0011,INVALID_DEBT",
    "0012,INVALID_DEBT"
  })
  void rejectBadImport(String suffix, String code) throws Exception {
    preview(token, "DEMO-" + suffix)
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value(code));
    assertEquals(0, db.queryForObject("select count(*) from loans", Integer.class));
  }

  @Test
  void creditChecksAreRestrictedAndDoNotMutateLoans() throws Exception {
    String id = create();
    String request = "{\"applicationReference\":\"DEMO-0001\",\"requestedAmount\":24000}";
    String endpoint = "/api/credit-checks";
    mvc.perform(post(endpoint).contentType("application/json").content(request))
        .andExpect(status().isUnauthorized());
    mvc.perform(
            post(endpoint)
                .header("Authorization", login("checkreviewer", "REVIEWER"))
                .contentType("application/json")
                .content(request))
        .andExpect(status().isForbidden());
    for (String auth : List.of(token, login("checkadmin", "ADMIN"))) {
      var response =
          mvc.perform(
                  post(endpoint)
                      .header("Authorization", auth)
                      .contentType("application/json")
                      .content(request))
              .andExpect(status().isServiceUnavailable())
              .andExpect(jsonPath("$.code").value("PROVIDER_DISABLED"))
              .andReturn()
              .getResponse();
      assertEquals(
          response.getHeader("X-Correlation-Id"),
          json.readTree(response.getContentAsString()).path("correlationId").asText());
    }
    assertEquals(
        "QUEUED",
        db.queryForObject(
            "select status from loans where id=?", String.class, UUID.fromString(id)));
    assertTrue(process());
    assertEquals(1, db.queryForObject("select count(*) from decisions", Integer.class));
  }
}
