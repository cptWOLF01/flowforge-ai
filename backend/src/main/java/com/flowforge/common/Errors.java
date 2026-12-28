package com.flowforge.common;

import static com.flowforge.common.Data.*;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestControllerAdvice
class Errors {

  @ExceptionHandler({
    IllegalArgumentException.class,
    org.springframework.dao.EmptyResultDataAccessException.class,
    org.springframework.dao.DataIntegrityViolationException.class,
  })
  ProblemDetail handle(Exception e) {
    if (
      e instanceof IllegalArgumentException
    ) return ProblemDetail.forStatusAndDetail(
      HttpStatus.BAD_REQUEST,
      e.getMessage()
    );
    return ProblemDetail.forStatus(
      e instanceof org.springframework.dao.EmptyResultDataAccessException
        ? HttpStatus.NOT_FOUND
        : HttpStatus.CONFLICT
    );
  }
}
