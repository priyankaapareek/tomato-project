package com.tomato.common;

import org.slf4j.LoggerFactory;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.*;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Map;
import java.util.stream.Collectors;

/** Every error leaves the API as {"error": {"code": "...", "message": "..."}}. */
@RestControllerAdvice
public class ErrorHandler extends ResponseEntityExceptionHandler {

    public static Map<String, Object> body(String code, String message) {
        return Map.of("error", Map.of("code", code, "message", message));
    }

    @ExceptionHandler(ApiException.class)
    ResponseEntity<Object> api(ApiException e) {
        return ResponseEntity.status(e.status).body(body(e.code, e.getMessage()));
    }

    /** MySQL rolled back one side of a deadlock or a lock wait: the client can simply retry. */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    ResponseEntity<Object> busy(PessimisticLockingFailureException e) {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(body("CONCURRENT_UPDATE", "Please retry"));
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<Object> unexpected(Exception e) {
        LoggerFactory.getLogger(ErrorHandler.class).error("Unexpected error", e);
        return ResponseEntity.internalServerError().body(body("INTERNAL_ERROR", "Something went wrong"));
    }

    /** Framework errors: bad JSON, missing header, wrong method, unknown path and so on. */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception e, Object ignored, HttpHeaders headers,
                                                             HttpStatusCode status, WebRequest request) {
        String message = e.getMessage();
        if (e instanceof MethodArgumentNotValidException invalid) {
            message = invalid.getFieldErrors().stream()
                    .map(f -> f.getField() + " " + f.getDefaultMessage())
                    .collect(Collectors.joining(", "));
        }
        String code = status.value() == 400 ? "BAD_REQUEST" : "HTTP_" + status.value();
        return ResponseEntity.status(status).headers(headers).body(body(code, message));
    }
}
