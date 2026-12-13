package com.throttlelink.web;

import com.throttlelink.link.LinkExceptions.AliasTakenException;
import com.throttlelink.link.LinkExceptions.InvalidRequestException;
import com.throttlelink.link.LinkExceptions.InvalidUrlException;
import com.throttlelink.link.LinkExceptions.LinkExpiredException;
import com.throttlelink.link.LinkExceptions.LinkNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps domain exceptions to HTTP status codes with a uniform JSON body. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler({InvalidUrlException.class, InvalidRequestException.class})
    public ResponseEntity<ErrorResponse> badRequest(RuntimeException e) {
        return body(HttpStatus.BAD_REQUEST, "bad_request", e.getMessage());
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> unreadableBody(HttpMessageNotReadableException e) {
        return body(HttpStatus.BAD_REQUEST, "bad_request", "Request body is missing or is not valid JSON");
    }

    @ExceptionHandler(AliasTakenException.class)
    public ResponseEntity<ErrorResponse> conflict(AliasTakenException e) {
        return body(HttpStatus.CONFLICT, "alias_taken", e.getMessage());
    }

    @ExceptionHandler(LinkNotFoundException.class)
    public ResponseEntity<ErrorResponse> notFound(LinkNotFoundException e) {
        return body(HttpStatus.NOT_FOUND, "not_found", e.getMessage());
    }

    @ExceptionHandler(LinkExpiredException.class)
    public ResponseEntity<ErrorResponse> gone(LinkExpiredException e) {
        return body(HttpStatus.GONE, "expired", e.getMessage());
    }

    private static ResponseEntity<ErrorResponse> body(HttpStatus status, String error, String message) {
        return ResponseEntity.status(status).body(new ErrorResponse(error, message));
    }
}
