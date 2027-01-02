package dev.credit;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.math.BigDecimal;
import java.net.*;
import java.nio.charset.StandardCharsets;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.w3c.dom.*;
import org.xml.sax.helpers.DefaultHandler;

@Component
class ProfileSources {
  static final String SOAP = "http://schemas.xmlsoap.org/soap/envelope/",
      NS = "urn:creditflow:demo";
  private final String income, debt;
  private final int timeout;
  private final ObjectReader reader;

  ProfileSources(
      @Value("${INCOME_URL:}") String income,
      @Value("${DEBT_URL:}") String debt,
      @Value("${IMPORT_TIMEOUT_MS:2500}") int timeout,
      ObjectMapper mapper) {
    if (timeout < 100 || timeout > 15000)
      throw new IllegalArgumentException("IMPORT_TIMEOUT_MS must be 100 to 15000");
    if (income.isBlank() != debt.isBlank())
      throw new IllegalArgumentException("Configure both synthetic providers");
    for (String value : new String[] {income, debt}) {
      if (value.isBlank()) continue;
      URI uri = URI.create(value);
      if (uri.getHost() == null
          || uri.getRawUserInfo() != null
          || uri.getQuery() != null
          || uri.getFragment() != null
          || !java.util.Set.of("http", "https").contains(uri.getScheme()))
        throw new IllegalArgumentException("Invalid provider URL");
    }
    this.income = income;
    this.debt = debt;
    this.timeout = timeout;
    reader =
        mapper
            .readerFor(JsonNode.class)
            .with(
                DeserializationFeature.FAIL_ON_TRAILING_TOKENS,
                DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY);
  }

  Profile fetch(ImportRequest request) {
    if (income.isBlank()) throw new ImportFailure("CONFIG", "IMPORT_DISABLED", 503);
    String ref = request.reference();
    byte[] json = call(income + "/" + ref, null);
    BigDecimal monthly;
    String employment;
    try {
      JsonNode data = reader.readTree(json);
      if (!ref.equals(data.path("reference").textValue())) throw new IllegalArgumentException();
      monthly = money(data.path("monthlyPay").textValue());
      employment =
          switch (data.path("employmentCode").asText()) {
            case "EMP" -> "SALARIED";
            case "SELF" -> "SELF_EMPLOYED";
            case "NONE" -> "UNEMPLOYED";
            default -> throw new IllegalArgumentException();
          };
    } catch (Exception invalid) {
      throw new ImportFailure("REST", "INVALID_INCOME", 502);
    }
    String body =
        """
<s:Envelope xmlns:s="%s" xmlns:d="%s"><s:Body><d:GetDebt><d:Reference>%s</d:Reference></d:GetDebt></s:Body></s:Envelope>
"""
            .formatted(SOAP, NS, ref);
    byte[] xml = call(debt, body);
    try {
      var factory = DocumentBuilderFactory.newInstance();
      factory.setNamespaceAware(true);
      factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
      factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
      var parser = factory.newDocumentBuilder();
      parser.setErrorHandler(new DefaultHandler());
      var doc = parser.parse(new ByteArrayInputStream(xml));
      var envelope = doc.getDocumentElement();
      if (!SOAP.equals(envelope.getNamespaceURI()) || !"Envelope".equals(envelope.getLocalName()))
        throw new IllegalArgumentException();
      Element payload = child(envelope, SOAP, "Body");
      if (payload.getElementsByTagNameNS(SOAP, "Fault").getLength() > 0)
        throw new ImportFailure("SOAP", "PROVIDER_FAULT", 502);
      Element result = child(payload, NS, "GetDebtResponse");
      if (!ref.equals(value(result, "Reference"))) throw new IllegalArgumentException();
      return new Profile(
          monthly,
          money(value(result, "MonthlyDebt")),
          money(value(result, "OtherPayments")),
          employment,
          request.amount(),
          request.months());
    } catch (ImportFailure e) {
      throw e;
    } catch (Exception invalid) {
      throw new ImportFailure("SOAP", "INVALID_DEBT", 502);
    }
  }

  private static Element child(Element element, String ns, String name) {
    var nodes = element.getElementsByTagNameNS(ns, name);
    if (nodes.getLength() != 1 || nodes.item(0).getParentNode() != element)
      throw new IllegalArgumentException();
    return (Element) nodes.item(0);
  }

  private static String value(Element element, String name) {
    var field = child(element, NS, name);
    if (field.getElementsByTagName("*").getLength() != 0) throw new IllegalArgumentException();
    return field.getTextContent().strip();
  }

  private static BigDecimal money(String text) {
    if (text == null || !text.matches("[0-9]{1,10}([.][0-9]{1,2})?"))
      throw new IllegalArgumentException();
    return new BigDecimal(text);
  }

  // Dedicated outbound connection: no internal service key or inbound JWT.
  private byte[] call(String url, String body) {
    String source = body == null ? "REST" : "SOAP";
    HttpURLConnection connection = null;
    try {
      connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(timeout);
      connection.setReadTimeout(timeout);
      connection.setRequestProperty("Accept", body == null ? "application/json" : "text/xml");
      if (body != null) {
        connection.setDoOutput(true);
        connection.setRequestProperty("Content-Type", "text/xml; charset=utf-8");
        connection.setRequestProperty("SOAPAction", "\"urn:creditflow:demo/GetDebt\"");
        try (var stream = connection.getOutputStream()) {
          stream.write(body.getBytes(StandardCharsets.UTF_8));
        }
      }
      int status = connection.getResponseCode();
      if (status != 200) throw new ImportFailure(source, "UPSTREAM_HTTP_" + status, 502);
      try (var stream = connection.getInputStream()) {
        byte[] bytes = stream.readNBytes(65537);
        if (bytes.length > 65536) throw new ImportFailure(source, "RESPONSE_LIMIT", 502);
        return bytes;
      }
    } catch (SocketTimeoutException e) {
      throw new ImportFailure(source, "TIMEOUT", 504);
    } catch (IOException e) {
      throw new ImportFailure(source, "UNAVAILABLE", 502);
    } finally {
      if (connection != null) connection.disconnect();
    }
  }
}
