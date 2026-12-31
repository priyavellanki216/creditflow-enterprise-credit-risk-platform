package dev.credit;

import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClientException;

@RestControllerAdvice
class Errors {
  @ExceptionHandler({RestClientException.class, DataAccessException.class})
  @ResponseStatus(HttpStatus.SERVICE_UNAVAILABLE)
  void unavailable() {}
}
