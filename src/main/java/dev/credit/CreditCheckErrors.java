package dev.credit;

import java.util.Map;
import org.slf4j.*;
import org.springframework.http.*;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice(assignableTypes = CreditChecks.class)
class CreditCheckErrors {
  private static final Logger log = LoggerFactory.getLogger(CreditCheckErrors.class);

  @ExceptionHandler({MethodArgumentNotValidException.class, HttpMessageNotReadableException.class})
  ResponseEntity<Map<String, String>> badRequest() {
    return error(400, "INVALID_CREDIT_REQUEST");
  }

  @ExceptionHandler(ProviderFailure.class)
  ResponseEntity<Map<String, String>> provider(ProviderFailure failure) {
    log.warn("Credit check failed code={} status={}", failure.code, failure.status);
    return error(failure.status, failure.code);
  }

  private ResponseEntity<Map<String, String>> error(int status, String code) {
    return ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore())
        .body(
            Map.of(
                "code",
                code,
                "correlationId",
                java.util.Objects.toString(MDC.get("correlationId"), "")));
  }
}
