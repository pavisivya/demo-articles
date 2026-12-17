package com.articlesdemo.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** A record from {@code /api/article_users}. Only the fields this service needs are mapped. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ArticleUser(String username, String about) {
}
