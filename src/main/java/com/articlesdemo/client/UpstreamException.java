package com.articlesdemo.client;

/** An upstream call failed and could not be recovered by retrying. Mapped to HTTP 502. */
public class UpstreamException extends RuntimeException {

    public UpstreamException(String message, Throwable cause) {
        super(message, cause);
    }
}
