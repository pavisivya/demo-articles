package com.articlesdemo.client;

/** An upstream call, or the overall request budget, timed out. Mapped to HTTP 504. */
public class UpstreamTimeoutException extends UpstreamException {

    public UpstreamTimeoutException(String message, Throwable cause) {
        super(message, cause);
    }
}
