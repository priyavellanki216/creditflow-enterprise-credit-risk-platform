package dev.credit;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.*;
import org.springframework.ws.client.core.WebServiceTemplate;
import org.springframework.ws.transport.http.HttpUrlConnectionMessageSender;

@ConfigurationProperties("credit.provider")
record CreditProviderSettings(String url, Duration connectTimeout, Duration readTimeout) {
  CreditProviderSettings {
    if (!url.isBlank()) {
      URI target = URI.create(url);
      if (!"http".equals(target.getScheme())
          || !"127.0.0.1".equals(target.getHost())
          || target.getPort() < 1
          || target.getPort() > 65535
          || target.getRawUserInfo() != null
          || !"/ws".equals(target.getRawPath())
          || target.getQuery() != null
          || target.getFragment() != null)
        throw new IllegalArgumentException("Expected simulator URL http://127.0.0.1:PORT/ws");
    }
    for (Duration timeout : new Duration[] {connectTimeout, readTimeout}) {
      if (timeout.compareTo(Duration.ofMillis(1)) < 0
          || timeout.compareTo(Duration.ofSeconds(30)) > 0)
        throw new IllegalArgumentException("Credit provider timeouts must be 1ms to 30s");
    }
  }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CreditProviderSettings.class)
class CreditProviderConfig {
  @Bean
  WebServiceTemplate creditTemplate(CreditProviderSettings settings) {
    var transport =
        new HttpUrlConnectionMessageSender() {
          @Override
          protected void prepareConnection(HttpURLConnection connection) throws IOException {
            super.prepareConnection(connection);
            connection.setInstanceFollowRedirects(false);
          }
        };
    transport.setConnectionTimeout(settings.connectTimeout());
    transport.setReadTimeout(settings.readTimeout());
    var template = new WebServiceTemplate();
    template.setMessageSender(transport);
    return template;
  }
}
