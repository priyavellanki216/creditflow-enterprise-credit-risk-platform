package dev.credit;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.dom.*;
import javax.xml.validation.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.ws.WebServiceException;
import org.springframework.ws.client.WebServiceIOException;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.soap.client.SoapFaultClientException;
import org.springframework.ws.soap.client.core.SoapActionCallback;
import org.w3c.dom.*;
import org.xml.sax.SAXException;

@Component
class CreditProviderClient {
  static final String NS = "urn:creditflow:provider:v1";
  private final WebServiceTemplate template;
  private final CreditProviderSettings settings;
  private final Schema schema;

  CreditProviderClient(WebServiceTemplate template, CreditProviderSettings settings)
      throws IOException, SAXException {
    this.template = template;
    this.settings = settings;
    var factory = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
    factory.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
    factory.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
    schema = factory.newSchema(new ClassPathResource("credit-provider/creditSchema.xsd").getURL());
  }

  CreditCheckResponse check(CreditCheckRequest input) {
    if (settings.url().isBlank()) throw new ProviderFailure("PROVIDER_DISABLED", 503);
    try {
      var output = new DOMResult();
      boolean received =
          template.sendSourceAndReceiveToResult(
              settings.url(), request(input), new SoapActionCallback(NS + "/CheckCredit"), output);
      if (!received
          || !(output.getNode() instanceof Document document)
          || document.getDocumentElement() == null) throw invalid();
      return map(document.getDocumentElement(), input);
    } catch (SoapFaultClientException fault) {
      throw new ProviderFailure("PROVIDER_FAULT", 502);
    } catch (WebServiceException failure) {
      for (Throwable t = failure; t != null; t = t.getCause()) {
        if (t instanceof SocketTimeoutException) throw new ProviderFailure("PROVIDER_TIMEOUT", 504);
      }
      if (failure instanceof WebServiceIOException)
        throw new ProviderFailure("PROVIDER_UNAVAILABLE", 502);
      throw invalid();
    }
  }

  private DOMSource request(CreditCheckRequest input) {
    try {
      Document doc =
          DocumentBuilderFactory.newDefaultNSInstance().newDocumentBuilder().newDocument();
      Element root = doc.createElementNS(NS, "c:CheckCreditRequest");
      doc.appendChild(root);
      append(root, "ApplicationReference", input.applicationReference());
      append(root, "RequestedAmount", input.requestedAmount().toPlainString());
      return new DOMSource(doc);
    } catch (ParserConfigurationException unavailable) {
      throw new IllegalStateException(unavailable);
    }
  }

  private static void append(Element parent, String name, String text) {
    var child = parent.getOwnerDocument().createElementNS(NS, "c:" + name);
    child.setTextContent(text);
    parent.appendChild(child);
  }

  private CreditCheckResponse map(Element root, CreditCheckRequest input) {
    if (!NS.equals(root.getNamespaceURI()) || !"CheckCreditResponse".equals(root.getLocalName()))
      throw invalid();
    try {
      schema.newValidator().validate(new DOMSource(root));
      String ref = value(root, "ApplicationReference");
      BigDecimal amount = new BigDecimal(value(root, "RequestedAmount").trim());
      if (!ref.equals(input.applicationReference())
          || amount.compareTo(input.requestedAmount()) != 0) throw invalid();
      return new CreditCheckResponse(ref, amount, ProviderSignal.valueOf(value(root, "Signal")));
    } catch (SAXException | IOException | IllegalArgumentException malformed) {
      throw invalid();
    }
  }

  private static String value(Element root, String name) {
    return root.getElementsByTagNameNS(NS, name).item(0).getTextContent();
  }

  private static ProviderFailure invalid() {
    return new ProviderFailure("INVALID_PROVIDER_RESPONSE", 502);
  }
}

class ProviderFailure extends RuntimeException {
  final String code;
  final int status;

  ProviderFailure(String code, int status) {
    this.code = code;
    this.status = status;
  }
}
