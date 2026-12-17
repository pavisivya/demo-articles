package com.articlesdemo.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.articlesdemo.client.Article;
import com.articlesdemo.client.ArticleUser;
import com.articlesdemo.client.ArticleUsersClient;
import com.articlesdemo.client.ArticlesClient;
import com.articlesdemo.client.PagedResponse;
import com.articlesdemo.client.UpstreamException;
import com.articlesdemo.client.UpstreamTimeoutException;
import com.articlesdemo.config.UpstreamProperties;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class AuthorHistoryServiceTest {

    private static final String AUTHOR = "epaga";

    private final ArticleUsersClient usersClient = mock(ArticleUsersClient.class);
    private final ArticlesClient articlesClient = mock(ArticlesClient.class);
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    @AfterEach
    void tearDown() {
        executor.shutdownNow();
    }

    private AuthorHistoryService service() {
        return service(Duration.ofSeconds(5), 100);
    }

    private AuthorHistoryService service(Duration overallTimeout, int maxPages) {
        UpstreamProperties props = new UpstreamProperties("http://unused", "/u", "/a", 10,
                new UpstreamProperties.Concurrency(1, 5, 10), Duration.ofSeconds(1), Duration.ofSeconds(1),
                overallTimeout, new UpstreamProperties.Retry(1, Duration.ZERO, Duration.ZERO), maxPages);
        return new AuthorHistoryService(usersClient, articlesClient, new HistoryAssembler(), executor, props);
    }

    private static PagedResponse<Article> page(int page, int total, int totalPages, String... titles) {
        List<Article> data = java.util.Arrays.stream(titles).map(t -> new Article(t, null, AUTHOR)).toList();
        return new PagedResponse<>(page, 10, total, totalPages, data);
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UpstreamException("interrupted", e);
        }
    }

    @Test
    void singlePageWithAbout() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.of(new ArticleUser(AUTHOR, "About")));
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 2, 1, "T1", "T2"));

        assertThat(service().getHistory(AUTHOR)).containsExactly("About", "T1", "T2");
        verify(articlesClient, times(1)).fetchPage(anyString(), anyInt());
    }

    @Test
    void multiPageKeepsPageOrderWhenPagesCompleteOutOfOrder() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.of(new ArticleUser(AUTHOR, "About")));
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 25, 3, "p1"));
        when(articlesClient.fetchPage(AUTHOR, 2)).thenAnswer(inv -> {
            sleep(200);
            return page(2, 25, 3, "p2");
        });
        when(articlesClient.fetchPage(AUTHOR, 3)).thenReturn(page(3, 25, 3, "p3"));

        assertThat(service().getHistory(AUTHOR)).containsExactly("About", "p1", "p2", "p3");
    }

    @Test
    void remainingPagesAreFetchedInParallel() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.empty());
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 50, 5, "p1"));
        for (int p = 2; p <= 5; p++) {
            int n = p;
            when(articlesClient.fetchPage(AUTHOR, n)).thenAnswer(inv -> {
                sleep(200);
                return page(n, 50, 5, "p" + n);
            });
        }

        long start = System.nanoTime();
        List<String> history = service().getHistory(AUTHOR);
        long elapsedMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(history).containsExactly("p1", "p2", "p3", "p4", "p5");
        assertThat(elapsedMs).as("4 pages x 200 ms run concurrently").isLessThan(600);
    }

    @Test
    void userLookupAndFirstPageRunConcurrently() {
        CountDownLatch bothStarted = new CountDownLatch(2);
        when(usersClient.findUser(AUTHOR)).thenAnswer(inv -> {
            bothStarted.countDown();
            assertThat(bothStarted.await(2, TimeUnit.SECONDS)).isTrue();
            return Optional.of(new ArticleUser(AUTHOR, "About"));
        });
        when(articlesClient.fetchPage(AUTHOR, 1)).thenAnswer(inv -> {
            bothStarted.countDown();
            assertThat(bothStarted.await(2, TimeUnit.SECONDS)).isTrue();
            return page(1, 1, 1, "T1");
        });

        assertThat(service().getHistory(AUTHOR)).containsExactly("About", "T1");
    }

    @Test
    void userWithoutArticlesReturnsAboutOnly() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.of(new ArticleUser(AUTHOR, "About")));
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 0, 0));

        assertThat(service().getHistory(AUTHOR)).containsExactly("About");
    }

    @Test
    void userWithBlankAboutAndNoArticlesReturnsEmptyHistory() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.of(new ArticleUser(AUTHOR, " ")));
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 0, 0));

        assertThat(service().getHistory(AUTHOR)).isEmpty();
    }

    @Test
    void articlesWithoutUserRecordReturnsTitlesOnly() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.empty());
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 1, 1, "T1"));

        assertThat(service().getHistory(AUTHOR)).containsExactly("T1");
    }

    @Test
    void unknownAuthorThrowsNotFound() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.empty());
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 0, 0));

        assertThatThrownBy(() -> service().getHistory(AUTHOR))
                .isInstanceOf(AuthorNotFoundException.class)
                .hasMessageContaining(AUTHOR);
    }

    @Test
    void onePageFailingFailsWholeRequestAndCancelsOthers() throws Exception {
        CountDownLatch slowPageInterrupted = new CountDownLatch(1);
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.empty());
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 30, 3, "p1"));
        when(articlesClient.fetchPage(AUTHOR, 2)).thenThrow(new UpstreamException("page 2 broke", null));
        when(articlesClient.fetchPage(AUTHOR, 3)).thenAnswer(inv -> {
            try {
                Thread.sleep(5_000);
            } catch (InterruptedException e) {
                slowPageInterrupted.countDown();
            }
            return page(3, 30, 3, "p3");
        });

        long start = System.nanoTime();
        assertThatThrownBy(() -> service().getHistory(AUTHOR))
                .isInstanceOf(UpstreamException.class)
                .hasMessage("page 2 broke");
        assertThat((System.nanoTime() - start) / 1_000_000).as("fails fast").isLessThan(2_000);
        assertThat(slowPageInterrupted.await(2, TimeUnit.SECONDS)).as("slow page cancelled").isTrue();
    }

    @Test
    void userLookupFailureFailsFastWhileFirstPageIsSlow() {
        when(usersClient.findUser(AUTHOR)).thenThrow(new UpstreamException("users broke", null));
        when(articlesClient.fetchPage(AUTHOR, 1)).thenAnswer(inv -> {
            sleep(5_000);
            return page(1, 1, 1, "T1");
        });

        long start = System.nanoTime();
        assertThatThrownBy(() -> service().getHistory(AUTHOR)).hasMessage("users broke");
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(2_000);
    }

    @Test
    void timeoutFromClientPropagates() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.empty());
        when(articlesClient.fetchPage(AUTHOR, 1)).thenThrow(new UpstreamTimeoutException("slow", null));

        assertThatThrownBy(() -> service().getHistory(AUTHOR)).isInstanceOf(UpstreamTimeoutException.class);
    }

    @Test
    void overallTimeoutIsEnforced() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.empty());
        when(articlesClient.fetchPage(AUTHOR, 1)).thenAnswer(inv -> {
            sleep(5_000);
            return page(1, 1, 1, "T1");
        });

        long start = System.nanoTime();
        assertThatThrownBy(() -> service(Duration.ofMillis(300), 100).getHistory(AUTHOR))
                .isInstanceOf(UpstreamTimeoutException.class)
                .hasMessageContaining("Overall");
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(2_000);
    }

    @Test
    void tooManyPagesIsRejectedWithoutFetchingThem() {
        when(usersClient.findUser(AUTHOR)).thenReturn(Optional.empty());
        when(articlesClient.fetchPage(AUTHOR, 1)).thenReturn(page(1, 50, 5, "p1"));

        assertThatThrownBy(() -> service(Duration.ofSeconds(5), 3).getHistory(AUTHOR))
                .isInstanceOf(UpstreamException.class)
                .hasMessageContaining("limit of 3");
        verify(articlesClient, never()).fetchPage(AUTHOR, 2);
    }
}
