package dev.credit.mock;

import java.math.BigDecimal;
import javax.xml.parsers.DocumentBuilderFactory;
import org.springframework.ws.server.endpoint.annotation.*;
import org.springframework.ws.soap.server.endpoint.annotation.*;
import org.w3c.dom.Element;

@Endpoint
class CreditEndpoint {
  static final String NS = "urn:creditflow:provider:v1";

  @PayloadRoot(namespace = NS, localPart = "CheckCreditRequest")
  @ResponsePayload
  public Element check(@RequestPayload Element request) throws Exception {
    String ref =
        request.getElementsByTagNameNS(NS, "ApplicationReference").item(0).getTextContent();
    if ("DEMO-9999".equals(ref)) throw new SimulatedOutage();
    var amount =
        new BigDecimal(
            request.getElementsByTagNameNS(NS, "RequestedAmount").item(0).getTextContent().trim());
    var doc = DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().newDocument();
    Element result = doc.createElementNS(NS, "c:CheckCreditResponse");
    doc.appendChild(result);
    add(result, "ApplicationReference", ref);
    add(result, "RequestedAmount", amount.toPlainString());
    add(result, "Signal", amount.compareTo(new BigDecimal("25000")) > 0 ? "REFER" : "CLEAR");
    return result;
  }

  private void add(Element root, String name, String value) {
    var child = root.getOwnerDocument().createElementNS(NS, "c:" + name);
    child.setTextContent(value);
    root.appendChild(child);
  }

  @SoapFault(faultCode = FaultCode.SERVER, faultStringOrReason = "Simulated provider unavailable")
  static class SimulatedOutage extends RuntimeException {}
}
