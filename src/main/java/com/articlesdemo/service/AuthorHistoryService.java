package com.articlesdemo.service;

import com.articlesdemo.client.Article;
import com.articlesdemo.client.ArticleUser;
import com.articlesdemo.client.ArticleUsersClient;
import com.articlesdemo.client.ArticlesClient;
import com.articlesdemo.client.PagedResponse;
import com.articlesdemo.client.UpstreamException;
import com.articlesdemo.config.UpstreamProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;

/**
 * Builds an author's history (Design §5):
 * <ol>
 *   <li>user lookup and articles page 1 run in parallel;</li>
 *   <li>pages 2..N are then fetched in parallel (capped by {@code upstream.max-concurrency});</li>
 *   <li>results are assembled in page order;</li>
 *   <li>the first failure cancels the remaining calls and fails the request.</li>
 * </ol>
 */
@Service
public class AuthorHistoryService {

    private static final Logger log = LoggerFactory.getLogger(AuthorHistoryService.class);

    private final ArticleUsersClient usersClient;
    private final ArticlesClient articlesClient;
    private final HistoryAssembler assembler;
    private final ExecutorService executor;
    private final UpstreamProperties props;

    public AuthorHistoryService(ArticleUsersClient usersClient, ArticlesClient articlesClient,
            HistoryAssembler assembler, @Qualifier("upstreamExecutor") ExecutorService executor,
            UpstreamProperties props) {
        this.usersClient = usersClient;
        this.articlesClient = articlesClient;
        this.assembler = assembler;
        this.executor = executor;
        this.props = props;
    }

    /**
     * @throws AuthorNotFoundException  if there is no user record and no articles
     * @throws UpstreamException        if any upstream call fails after retries
     * @throws com.articlesdemo.client.UpstreamTimeoutException if a call or the overall budget times out
     */
    public List<String> getHistory(String username) {
        long deadline = System.nanoTime() + props.overallTimeout().toNanos();

        try (FailFastScope scope = new FailFastScope(executor, deadline)) {
            CompletableFuture<Optional<ArticleUser>> user = scope.fork(() -> usersClient.findUser(username));
            CompletableFuture<PagedResponse<Article>> firstPage =
                    scope.fork(() -> articlesClient.fetchPage(username, 1));

            scope.await(List.of(firstPage));
            PagedResponse<Article> first = firstPage.join();
            int totalPages = first.totalPages();
            if (totalPages > props.maxPages()) {
                throw new UpstreamException("Author " + username + " has " + totalPages
                        + " pages of articles, more than the configured limit of " + props.maxPages(), null);
            }
            log.debug("Author {} has {} article(s) on {} page(s)", username, first.total(), totalPages);

            List<CompletableFuture<PagedResponse<Article>>> pages = new ArrayList<>();
            pages.add(firstPage);
            for (int page = 2; page <= totalPages; page++) {
                int pageNumber = page;
                pages.add(scope.fork(() -> articlesClient.fetchPage(username, pageNumber)));
            }

            List<CompletableFuture<?>> remaining = new ArrayList<>(pages);
            remaining.add(user);
            scope.await(remaining);

            Optional<ArticleUser> foundUser = user.join();
            if (foundUser.isEmpty() && first.total() == 0) {
                throw new AuthorNotFoundException(username);
            }

            List<List<Article>> pagesInOrder = pages.stream().map(p -> p.join().data()).toList();
            return assembler.assemble(foundUser.map(ArticleUser::about).orElse(null), pagesInOrder);
        }
    }
}
