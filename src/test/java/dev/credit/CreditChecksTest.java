package dev.credit;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.math.BigDecimal;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class CreditChecksTest {
  final CreditProviderClient client = mock(CreditProviderClient.class);
  final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(new CreditChecks(client))
          .setControllerAdvice(new CreditCheckErrors())
          .build();
  static final String REQUEST =
      "{\"applicationReference\":\"DEMO-0001\",\"requestedAmount\":125.25}";

  ResultActions send(String json) throws Exception {
    return mvc.perform(post("/api/credit-checks").contentType("application/json").content(json));
  }

  @Test
  void mapsJson() throws Exception {
    var amount = new BigDecimal("125.25");
    when(client.check(new CreditCheckRequest("DEMO-0001", amount)))
        .thenReturn(new CreditCheckResponse("DEMO-0001", amount, ProviderSignal.REFER));
    send(REQUEST)
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.requestedAmount").value(125.25))
        .andExpect(jsonPath("$.signal").value("REFER"))
        .andExpect(header().string("Cache-Control", "no-store"));
  }

  @ParameterizedTest
  @ValueSource(strings = {"{}", "{", "bad-ref", "0", "-10", "0.001", "10000000000", "null"})
  void rejectBeforeSending(String value) throws Exception {
    String json =
        value.startsWith("{")
            ? value
            : value.equals("bad-ref")
                ? REQUEST.replace("DEMO-0001", "REAL")
                : REQUEST.replace("125.25", value);
    send(json)
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.code").value("INVALID_CREDIT_REQUEST"));
    verifyNoInteractions(client);
  }

  @Test
  void safeFault() throws Exception {
    when(client.check(any())).thenThrow(new ProviderFailure("PROVIDER_FAULT", 502));
    send(REQUEST)
        .andExpect(status().isBadGateway())
        .andExpect(jsonPath("$.code").value("PROVIDER_FAULT"))
        .andExpect(jsonPath("$.trace").doesNotExist())
        .andExpect(jsonPath("$.message").doesNotExist());
  }
}
