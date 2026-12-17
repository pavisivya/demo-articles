package com.articlesdemo.client;

import com.articlesdemo.config.UpstreamProperties;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

/** Fetches one page of an author's articles from {@code /api/articles}. */
@Component
public class ArticlesClient {

    private static final ParameterizedTypeReference<PagedResponse<Article>> TYPE =
            new ParameterizedTypeReference<>() {};

    private final UpstreamHttpExecutor http;
    private final String path;

    public ArticlesClient(UpstreamHttpExecutor http, UpstreamProperties props) {
        this.http = http;
        this.path = props.articlesPath();
    }

    public PagedResponse<Article> fetchPage(String author, int page) {
        // Values passed as URI template variables so they are encoded exactly once (Design §4.1).
        PagedResponse<Article> response = http.get(
                uri -> uri.path(path)
                        .queryParam("author", "{author}")
                        .queryParam("page", "{page}")
                        .build(author, page),
                TYPE, "articles page " + page);
        if (response == null) {
            throw new UpstreamException("Empty response body for articles page " + page, null);
        }
        return response;
    }
}
