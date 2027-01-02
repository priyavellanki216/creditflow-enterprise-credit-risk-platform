package dev.credit.mock;

import java.util.List;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.web.servlet.ServletRegistrationBean;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.ws.config.annotation.*;
import org.springframework.ws.server.EndpointInterceptor;
import org.springframework.ws.soap.server.endpoint.interceptor.PayloadValidatingInterceptor;
import org.springframework.ws.transport.http.MessageDispatcherServlet;
import org.springframework.ws.wsdl.wsdl11.SimpleWsdl11Definition;
import org.springframework.xml.xsd.SimpleXsdSchema;

@SpringBootApplication
@EnableWs
public class MockProvider extends WsConfigurerAdapter {
  public static void main(String[] args) {
    SpringApplication.run(MockProvider.class, args);
  }

  @Bean
  ServletRegistrationBean<MessageDispatcherServlet> soap(ApplicationContext context) {
    var servlet = new MessageDispatcherServlet();
    servlet.setApplicationContext(context);
    servlet.setTransformWsdlLocations(true);
    return new ServletRegistrationBean<>(servlet, "/ws/*");
  }

  @Bean(name = "credit")
  SimpleWsdl11Definition contract() {
    return new SimpleWsdl11Definition(new ClassPathResource("credit-provider/credit.wsdl"));
  }

  @Bean(name = "creditSchema")
  SimpleXsdSchema schema() {
    return new SimpleXsdSchema(new ClassPathResource("credit-provider/creditSchema.xsd"));
  }

  @Override
  public void addInterceptors(List<EndpointInterceptor> interceptors) {
    var validation = new PayloadValidatingInterceptor();
    validation.setXsdSchema(schema());
    validation.setValidateRequest(true);
    validation.setValidateResponse(true);
    try {
      validation.afterPropertiesSet();
    } catch (Exception e) {
      throw new IllegalStateException("Invalid credit schema", e);
    }
    interceptors.add(validation);
  }
}
