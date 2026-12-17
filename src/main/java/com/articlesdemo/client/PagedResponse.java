package com.articlesdemo.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.Objects;

/** Envelope shared by both upstream APIs. A missing or null {@code data} becomes an empty list. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record PagedResponse<T>(
        int page,
        @JsonProperty("per_page") int perPage,
        int total,
        @JsonProperty("total_pages") int totalPages,
        List<T> data) {

    public PagedResponse {
        data = data == null ? List.of() : data.stream().filter(Objects::nonNull).toList();
    }
}
