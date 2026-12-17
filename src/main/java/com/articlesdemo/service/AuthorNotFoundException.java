package com.articlesdemo.service;

/** No user record and no articles exist for the author. Mapped to HTTP 404. */
public class AuthorNotFoundException extends RuntimeException {

    private final String username;

    public AuthorNotFoundException(String username) {
        super("Author not found: " + username);
        this.username = username;
    }

    public String username() {
        return username;
    }
}
