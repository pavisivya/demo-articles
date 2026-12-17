package com.articlesdemo.api;

import com.articlesdemo.client.UpstreamException;
import com.articlesdemo.client.UpstreamTimeoutException;
import com.articlesdemo.service.AuthorNotFoundException;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Maps domain errors to RFC 7807 problem details. Upstream error details are logged, not returned,
 * so internal URLs and stack traces are never exposed to callers.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(AuthorNotFoundException.class)
    ProblemDetail handleNotFound(AuthorNotFoundException e) {
        ProblemDetail problem = problem(HttpStatus.NOT_FOUND, "Author not found",
                "No user record or articles found for author '" + e.username() + "'.");
        problem.setProperty("username", e.username());
        return problem;
    }

    @ExceptionHandler(UpstreamTimeoutException.class)
    ProblemDetail handleUpstreamTimeout(UpstreamTimeoutException e) {
        log.warn("Upstream timeout: {}", e.getMessage(), e);
        return problem(HttpStatus.GATEWAY_TIMEOUT, "Upstream timeout",
                "The articles service did not respond in time. Please retry later.");
    }

    @ExceptionHandler(UpstreamException.class)
    ProblemDetail handleUpstream(UpstreamException e) {
        log.warn("Upstream failure: {}", e.getMessage(), e);
        return problem(HttpStatus.BAD_GATEWAY, "Upstream failure",
                "The articles service returned an error. Please retry later.");
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        problem.setType(URI.create("about:blank"));
        return problem;
    }
}
