package dev.credit.mock;

import static org.junit.jupiter.api.Assertions.*;

import java.net.URI;
import java.net.http.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class MockProviderTest {
  @LocalServerPort int port;

  HttpResponse<String> send(String path, String payload) throws Exception {
    var req = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/ws" + path));
    if (payload != null)
      req.header("Content-Type", "text/xml")
          .header("SOAPAction", "\"urn:creditflow:provider:v1/CheckCredit\"")
          .POST(HttpRequest.BodyPublishers.ofString(payload));
    try (var http = HttpClient.newHttpClient()) {
      return http.send(req.build(), HttpResponse.BodyHandlers.ofString());
    }
  }

  static final String SAMPLE =
      """
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:c="urn:creditflow:provider:v1"><s:Body><c:CheckCreditRequest><c:ApplicationReference>DEMO-0001</c:ApplicationReference><c:RequestedAmount>25000</c:RequestedAmount></c:CheckCreditRequest></s:Body></s:Envelope>
""";

  @Test
  void contract() throws Exception {
    var wsdl = send("/credit.wsdl", null);
    assertEquals(200, wsdl.statusCode());
    assertTrue(wsdl.body().contains("creditSchema.xsd"));
    assertTrue(wsdl.body().contains(":" + port + "/ws"));
    assertTrue(send("/creditSchema.xsd", null).body().contains("CheckCreditResponse"));
  }

  @Test
  void threshold() throws Exception {
    assertTrue(send("", SAMPLE).body().contains(">CLEAR<"));
    assertTrue(send("", SAMPLE.replace("25000", "25000.01")).body().contains(">REFER<"));
  }

  @Test
  void fault() throws Exception {
    var failure = send("", SAMPLE.replace("0001", "9999"));
    assertEquals(500, failure.statusCode());
    assertTrue(failure.body().contains("Simulated provider unavailable"));
  }

  @Test
  void validation() throws Exception {
    var failure = send("", SAMPLE.replace("25000", "-1"));
    assertEquals(500, failure.statusCode());
    assertTrue(failure.body().contains("Fault"));
  }
}
