package dev.credit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sun.net.httpserver.HttpServer;
import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ws.client.core.WebServiceTemplate;

class CreditProviderClientTest {
  static final CreditCheckRequest REQUEST =
      new CreditCheckRequest("DEMO-1234", new BigDecimal("12.30"));
  static final String RESULT =
      """
<c:CheckCreditResponse xmlns:c="urn:creditflow:provider:v1"><c:ApplicationReference>DEMO-1234</c:ApplicationReference><c:RequestedAmount>12.3</c:RequestedAmount><c:Signal>CLEAR</c:Signal></c:CheckCreditResponse>
""";
  HttpServer server;
  AtomicReference<String> posted = new AtomicReference<>();
  AtomicReference<String> action = new AtomicReference<>();

  CreditProviderClient fixture(String payload, int status, int delay) throws Exception {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/ws",
        x -> {
          try (x) {
            posted.set(new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            action.set(x.getRequestHeaders().getFirst("SOAPAction"));
            if (delay > 0)
              try {
                Thread.sleep(delay);
              } catch (InterruptedException done) {
                Thread.currentThread().interrupt();
                return;
              }
            var bytes =
                ("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>"
                        + payload
                        + "</s:Body></s:Envelope>")
                    .getBytes(StandardCharsets.UTF_8);
            x.getResponseHeaders().set("Content-Type", "text/xml; charset=utf-8");
            x.sendResponseHeaders(status, bytes.length);
            x.getResponseBody().write(bytes);
          }
        });
    server.start();
    var settings =
        new CreditProviderSettings(
            "http://127.0.0.1:" + server.getAddress().getPort() + "/ws",
            Duration.ofSeconds(1),
            Duration.ofMillis(delay > 0 ? 100 : 3000));
    return new CreditProviderClient(new CreditProviderConfig().creditTemplate(settings), settings);
  }

  @AfterEach
  void stop() {
    if (server != null) server.stop(0);
  }

  @Test
  void roundTrip() throws Exception {
    var result = fixture(RESULT, 200, 0).check(REQUEST);
    assertEquals("DEMO-1234", result.applicationReference());
    assertEquals(ProviderSignal.CLEAR, result.signal());
    assertEquals(0, REQUEST.requestedAmount().compareTo(result.requestedAmount()));
    assertEquals("\"urn:creditflow:provider:v1/CheckCredit\"", action.get());
    assertTrue(posted.get().contains("CheckCreditRequest"));
    assertTrue(posted.get().contains(">12.30<"));
    assertTrue(posted.get().contains(">DEMO-1234<"));
  }

  @Test
  void fault() throws Exception {
    var client =
        fixture(
            "<s:Fault><faultcode>s:Server</faultcode><faultstring>private"
                + " diagnostic</faultstring></s:Fault>",
            500,
            0);
    assertEquals(
        "PROVIDER_FAULT", assertThrows(ProviderFailure.class, () -> client.check(REQUEST)).code);
  }

  @Test
  void timeout() throws Exception {
    var client = fixture(RESULT, 200, 700);
    assertEquals(504, assertThrows(ProviderFailure.class, () -> client.check(REQUEST)).status);
  }

  @ParameterizedTest
  @ValueSource(strings = {"reference", "amount", "signal", "namespace", "missing", "truncated"})
  void invalid(String variant) throws Exception {
    String response =
        switch (variant) {
          case "reference" -> RESULT.replace("1234", "0000");
          case "amount" -> RESULT.replace("12.3", "44");
          case "signal" -> RESULT.replace("CLEAR", "UNKNOWN");
          case "namespace" -> RESULT.replace("v1", "v2");
          case "missing" -> RESULT.replace("<c:Signal>CLEAR</c:Signal>", "");
          default -> "<broken>";
        };
    var client = fixture(response, 200, 0);
    var failure = assertThrows(ProviderFailure.class, () -> client.check(REQUEST));
    assertEquals(502, failure.status);
  }

  @Test
  void disabledNoCall() throws Exception {
    var ws = mock(WebServiceTemplate.class);
    var client =
        new CreditProviderClient(
            ws, new CreditProviderSettings("", Duration.ofSeconds(1), Duration.ofSeconds(1)));
    assertEquals(503, assertThrows(ProviderFailure.class, () -> client.check(REQUEST)).status);
    verifyNoInteractions(ws);
  }

  @Test
  void rejectExternalAndInfiniteSettings() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new CreditProviderSettings(
                "https://invalid.example/ws", Duration.ofSeconds(1), Duration.ofSeconds(1)));
    assertThrows(
        IllegalArgumentException.class,
        () -> new CreditProviderSettings("", Duration.ZERO, Duration.ofSeconds(1)));
  }
}
