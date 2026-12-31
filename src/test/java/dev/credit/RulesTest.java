package dev.credit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class RulesTest {
  @ParameterizedTest
  @CsvSource({
    "0,APPROVED",
    "2499.99,APPROVED",
    "2500,MANUAL_REVIEW",
    "3999.99,MANUAL_REVIEW",
    "4000,REJECTED"
  })
  void exactBoundaries(String debt, String expected) {
    var p =
        new Profile(
            BigDecimal.valueOf(10000),
            new BigDecimal(debt),
            BigDecimal.ZERO,
            "SALARIED",
            BigDecimal.valueOf(12000),
            12);
    var r =
        new Rules()
            .evaluate(
                new Check(
                    p,
                    new Policy(
                        BigDecimal.TEN,
                        BigDecimal.valueOf(12000),
                        BigDecimal.valueOf(35),
                        BigDecimal.valueOf(50))));
    assertEquals(expected, r.outcome());
    assertEquals(
        new BigDecimal(debt).add(BigDecimal.valueOf(1000)).movePointLeft(2).setScale(4), r.dti());
  }

  @Test
  void multipleReasons() {
    var p =
        new Profile(
            BigDecimal.TEN, BigDecimal.ZERO, BigDecimal.ONE, "UNEMPLOYED", BigDecimal.TEN, 1);
    var r =
        new Rules()
            .evaluate(
                new Check(
                    p,
                    new Policy(
                        BigDecimal.valueOf(11),
                        BigDecimal.ONE,
                        BigDecimal.TEN,
                        BigDecimal.valueOf(90))));
    assertEquals("LOW_INCOME,EXCESS_AMOUNT,DTI_LIMIT,VERIFY_INCOME_SOURCE", r.reasons());
    assertEquals("HIGH", r.risk());
  }

  @Test
  void noPrivilegeEscalation() {
    var store = mock(Accounts.class);
    var auth = new Auth(store, null);
    var input = new Credentials("admin", UUID.randomUUID().toString());
    auth.register(input);
    verify(store)
        .saveAndFlush(
            argThat(
                a ->
                    a.role.equals("LOAN_OFFICER")
                        && !a.passwordHash.equals(input.password())
                        && auth.hash.matches(input.password(), a.passwordHash)));
  }
}
