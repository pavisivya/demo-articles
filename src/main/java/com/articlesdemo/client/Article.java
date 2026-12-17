package com.articlesdemo.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/** A record from {@code /api/articles}. Only the fields this service needs are mapped. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record Article(
        String title,
        @JsonProperty("story_title") String storyTitle,
        String author) {
}
