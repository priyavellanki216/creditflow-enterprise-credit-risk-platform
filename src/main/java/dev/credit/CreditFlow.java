package dev.credit;

import java.time.Duration;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.context.annotation.Bean;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.scheduling.annotation.*;
import org.springframework.web.client.RestClient;

@SpringBootApplication
@EnableScheduling
public class CreditFlow {
  public static void main(String[] args) {
    SpringApplication.run(CreditFlow.class, args);
  }

  @Bean
  RestClient client(
      @org.springframework.beans.factory.annotation.Value("${INTERNAL_KEY}") String key) {
    if (key.length() < 32) throw new IllegalStateException("Short internal key");
    var f = new SimpleClientHttpRequestFactory();
    f.setConnectTimeout(Duration.ofSeconds(2));
    f.setReadTimeout(Duration.ofSeconds(4));
    return RestClient.builder().requestFactory(f).defaultHeader("X-Service-Key", key).build();
  }
}
