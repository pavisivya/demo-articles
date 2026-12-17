package com.articlesdemo.client;

import com.articlesdemo.config.UpstreamProperties;
import java.util.Optional;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.stereotype.Component;

/** Looks up an author in {@code /api/article_users}. */
@Component
public class ArticleUsersClient {

    private static final ParameterizedTypeReference<PagedResponse<ArticleUser>> TYPE =
            new ParameterizedTypeReference<>() {};

    private final UpstreamHttpExecutor http;
    private final String path;

    public ArticleUsersClient(UpstreamHttpExecutor http, UpstreamProperties props) {
        this.http = http;
        this.path = props.articleUsersPath();
    }

    /** Returns the first record whose {@code username} exactly matches, if any. */
    public Optional<ArticleUser> findUser(String username) {
        // Value passed as a URI template variable so it is encoded exactly once (Design §4.1).
        PagedResponse<ArticleUser> response = http.get(
                uri -> uri.path(path).queryParam("username", "{username}").build(username),
                TYPE, "article_users");
        if (response == null) {
            return Optional.empty();
        }
        return response.data().stream()
                .filter(user -> username.equals(user.username()))
                .findFirst();
    }
}
