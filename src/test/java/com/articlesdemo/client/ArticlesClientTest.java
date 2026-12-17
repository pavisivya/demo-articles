package com.articlesdemo.client;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.articlesdemo.config.UpstreamProperties;
import com.articlesdemo.support.TestUpstream;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ArticlesClientTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private static final String EMPTY = "{\"page\":1,\"per_page\":10,\"total\":0,\"total_pages\":0,\"data\":[]}";

    private ArticlesClient client;

    @BeforeEach
    void setUp() {
        UpstreamProperties props = TestUpstream.props(wm.baseUrl());
        client = new ArticlesClient(TestUpstream.executor(props), props);
    }

    @Test
    void fetchesRequestedPage() {
        wm.stubFor(get(urlEqualTo("/api/articles?author=epaga&page=2&per_page=10")).willReturn(okJson("""
                {"page":2,"per_page":10,"total":12,"total_pages":2,"data":[
                  {"title":"T1","story_title":null,"author":"epaga"},
                  {"title":null,"story_title":"S2","author":"epaga"}]}""")));

        PagedResponse<Article> page = client.fetchPage("epaga", 2);

        assertThat(page.page()).isEqualTo(2);
        assertThat(page.total()).isEqualTo(12);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.data()).containsExactly(
                new Article("T1", null, "epaga"), new Article(null, "S2", "epaga"));
    }

    @Test
    void handlesEmptyData() {
        wm.stubFor(get(urlEqualTo("/api/articles?author=ghost&page=1&per_page=10")).willReturn(okJson(EMPTY)));

        PagedResponse<Article> page = client.fetchPage("ghost", 1);

        assertThat(page.total()).isZero();
        assertThat(page.data()).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
    @MethodSource("com.articlesdemo.client.EncodingCases#cases")
    void encodesAuthorExactlyOnce(String author, String expectedOnWire) {
        wm.stubFor(any(anyUrl()).willReturn(okJson(EMPTY)));

        client.fetchPage(author, 3);

        LoggedRequest request = wm.getAllServeEvents().getFirst().getRequest();
        assertThat(request.getUrl()).isEqualTo("/api/articles?author=" + expectedOnWire + "&page=3&per_page=10");
        // The author value can never smuggle in a second "page" parameter.
        assertThat(request.queryParameter("page").values()).containsExactly("3");
        assertThat(request.queryParameter("per_page").values()).containsExactly("10");
    }

    @Test
    void sendsConfiguredPerPage() {
        UpstreamProperties props = new UpstreamProperties(wm.baseUrl(), "/api/article_users", "/api/articles", 50,
                new UpstreamProperties.Concurrency(1, 5, 10), Duration.ofMillis(500), Duration.ofSeconds(1),
                Duration.ofSeconds(5), new UpstreamProperties.Retry(1, Duration.ofMillis(10), Duration.ofMillis(10)),
                100);
        wm.stubFor(get(urlEqualTo("/api/articles?author=epaga&page=1&per_page=50")).willReturn(okJson(EMPTY)));

        new ArticlesClient(TestUpstream.executor(props), props).fetchPage("epaga", 1);

        wm.verify(1, getRequestedFor(urlEqualTo("/api/articles?author=epaga&page=1&per_page=50")));
    }
}
