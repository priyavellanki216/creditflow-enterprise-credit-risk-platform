package dev.credit;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;

class DemoSources {
  static HttpServer server;

  static String start() {
    try {
      server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
      server.createContext(
          "/income",
          x -> {
            String ref = x.getRequestURI().getPath().substring(8);
            String response =
                """
                {"reference":"%s","employmentCode":"EMP","monthlyPay":"5000.00"}
                """
                    .formatted(ref);
            reply(
                x,
                switch (ref) {
                  case "DEMO-0002" -> response.replace(ref, "DEMO-1111");
                  case "DEMO-0003" -> response.replace("5000.00", "-4");
                  case "DEMO-0004" -> response.replace("5000.00", "0");
                  case "DEMO-0005" -> "x".repeat(65537);
                  case "DEMO-0006" -> "{";
                  case "DEMO-0007" -> response.replace("EMP", "UNKNOWN");
                  default -> response;
                },
                ref.equals("DEMO-0008") ? 503 : 200);
          });
      server.createContext(
          "/debt",
          x -> {
            String req = new String(x.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            if (!"POST".equals(x.getRequestMethod())
                || !"\"urn:creditflow:demo/GetDebt\""
                    .equals(x.getRequestHeaders().getFirst("SOAPAction"))
                || !req.contains("<d:GetDebt>")) {
              reply(x, "bad contract", 400);
              return;
            }
            String response =
                """
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:d="urn:creditflow:demo"><s:Body><d:GetDebtResponse><d:Reference>DEMO-0001</d:Reference><d:MonthlyDebt>950</d:MonthlyDebt><d:OtherPayments>100</d:OtherPayments></d:GetDebtResponse></s:Body></s:Envelope>
""";
            if (req.contains("DEMO-0004")) response = response.replace("0001", "0004");
            if (req.contains("DEMO-0009"))
              response =
                  response.replaceAll(
                      "<d:GetDebtResponse>.*</d:GetDebtResponse>",
                      "<s:Fault><faultstring>private</faultstring></s:Fault>");
            if (req.contains("DEMO-0010"))
              response = "<!DOCTYPE x>" + response.replace("0001", "0010");
            if (req.contains("DEMO-0011"))
              response = response.replace("0001", "0011").replace("950", "1.234");
            reply(x, response, 200);
          });
      server.start();
      return "http://127.0.0.1:" + server.getAddress().getPort();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static void reply(HttpExchange x, String response, int status) throws IOException {
    try (x) {
      if (x.getRequestHeaders().containsKey("Authorization")
          || x.getRequestHeaders().containsKey("X-Service-Key")) status = 403;
      byte[] body = response.getBytes(StandardCharsets.UTF_8);
      x.sendResponseHeaders(status, body.length);
      x.getResponseBody().write(body);
    }
  }
}
