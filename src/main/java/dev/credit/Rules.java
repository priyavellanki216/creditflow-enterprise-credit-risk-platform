package dev.credit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;

record Profile(
    @Positive @Digits(integer = 10, fraction = 2) @NotNull BigDecimal income,
    @NotNull @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal liabilities,
    @NotNull @PositiveOrZero @Digits(integer = 10, fraction = 2) BigDecimal obligations,
    @NotNull @Pattern(regexp = "SALARIED|SELF_EMPLOYED|UNEMPLOYED") String employment,
    @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal amount,
    @Min(1) @Max(360) int months) {}

record Policy(
    @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal minimum,
    @NotNull @Positive @Digits(integer = 10, fraction = 2) BigDecimal ceiling,
    @NotNull @Positive @Digits(integer = 3, fraction = 2) BigDecimal reviewAt,
    @NotNull @Max(100) @Positive @Digits(integer = 3, fraction = 2) BigDecimal rejectAt) {}

record Check(@Valid @NotNull Profile profile, @NotNull @Valid Policy policy) {}

record Result(BigDecimal dti, String risk, String outcome, String reasons) {}

@RestController
class Rules {
  @PostMapping("/internal/profile")
  Profile validate(@Valid @RequestBody Profile input) {
    return input;
  }

  @PostMapping("/internal/risk")
  Result evaluate(@RequestBody @Valid Check check) {
    var p = check.profile();
    var c = check.policy();
    var term = BigDecimal.valueOf(p.months());
    var numerator =
        p.liabilities().add(p.obligations()).multiply(term).add(p.amount()).movePointRight(2);
    var denominator = p.income().multiply(term);
    List<String> reasons = new ArrayList<>();
    if (p.income().compareTo(c.minimum()) < 0) reasons.add("LOW_INCOME");
    if (p.amount().compareTo(c.ceiling()) > 0) reasons.add("EXCESS_AMOUNT");
    if (numerator.compareTo(denominator.multiply(c.rejectAt())) >= 0) reasons.add("DTI_LIMIT");
    boolean reject = !reasons.isEmpty();
    if (!reject && numerator.compareTo(denominator.multiply(c.reviewAt())) >= 0)
      reasons.add("DTI_BORDERLINE");
    if (p.employment().equals("UNEMPLOYED")) reasons.add("VERIFY_INCOME_SOURCE");
    boolean pass = reasons.isEmpty();
    return new Result(
        numerator.divide(denominator, 4, RoundingMode.HALF_UP),
        reject ? "HIGH" : pass ? "LOW" : "MEDIUM",
        reject ? "REJECTED" : pass ? "APPROVED" : "MANUAL_REVIEW",
        pass ? "WITHIN_POLICY" : String.join(",", reasons));
  }
}
