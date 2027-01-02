package dev.credit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Validator;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.jdbc.core.JdbcTemplate;

class ProfileImportTest {
  @Test
  void disabledByDefault() {
    var sources = new ProfileSources("", "", 2500, new ObjectMapper());
    var db = mock(JdbcTemplate.class);
    var api = new ProfileImport(sources, mock(Validator.class), db);
    assertEquals(503, api.preview(null).getStatusCode().value());
    verifyNoInteractions(db);
  }

  @Test
  void timeoutIsTracked() {
    var sources = mock(ProfileSources.class);
    var db = mock(JdbcTemplate.class);
    var api = new ProfileImport(sources, mock(Validator.class), db);
    var id = UUID.randomUUID();
    try (var ignored = MDC.putCloseable("correlationId", id.toString())) {
      when(sources.fetch(any())).thenThrow(new ImportFailure("SOAP", "TIMEOUT", 504));
      assertEquals(504, api.preview(null).getStatusCode().value());
      verify(db).update(anyString(), eq(id), eq("SOAP"), eq("TIMEOUT"));
    }
  }

  @Test
  void rejectIncompleteConfig() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new ProfileSources("http://localhost/income", "", 2500, new ObjectMapper()));
    assertThrows(
        IllegalArgumentException.class, () -> new ProfileSources("", "", 0, new ObjectMapper()));
  }
}
