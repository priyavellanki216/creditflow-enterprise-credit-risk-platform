package dev.credit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

record CreditCheckRequest(
    @NotNull @Pattern(regexp = "DEMO-[0-9]{4}") String applicationReference,
    @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal requestedAmount) {}

enum ProviderSignal {
  CLEAR,
  REFER
}

record CreditCheckResponse(
    String applicationReference, BigDecimal requestedAmount, ProviderSignal signal) {}

/** An advisory lookup only. It never creates a loan, updates a profile or runs a policy. */
@RestController
@RequestMapping("/api/credit-checks")
class CreditChecks {
  private final CreditProviderClient client;

  CreditChecks(CreditProviderClient client) {
    this.client = client;
  }

  @PostMapping(
      consumes = MediaType.APPLICATION_JSON_VALUE,
      produces = MediaType.APPLICATION_JSON_VALUE)
  ResponseEntity<CreditCheckResponse> check(@Valid @RequestBody CreditCheckRequest input) {
    return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(client.check(input));
  }
}
