package com.articlesdemo.client;

import static com.github.tomakehurst.wiremock.client.WireMock.any;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.articlesdemo.config.UpstreamProperties;
import com.articlesdemo.support.TestUpstream;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ArticleUsersClientTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance().options(wireMockConfig().dynamicPort()).build();

    private ArticleUsersClient client;

    @BeforeEach
    void setUp() {
        UpstreamProperties props = TestUpstream.props(wm.baseUrl());
        client = new ArticleUsersClient(TestUpstream.executor(props), props);
    }

    private static String page(String data) {
        return "{\"page\":1,\"per_page\":10,\"total\":1,\"total_pages\":1,\"data\":[" + data + "]}";
    }

    @Test
    void returnsMatchingUser() {
        wm.stubFor(get(urlEqualTo("/api/article_users?username=epaga"))
                .willReturn(okJson(page("{\"username\":\"epaga\",\"about\":\"Java dev\"}"))));

        assertThat(client.findUser("epaga")).contains(new ArticleUser("epaga", "Java dev"));
    }

    @Test
    void returnsEmptyWhenNoRecords() {
        wm.stubFor(get(urlEqualTo("/api/article_users?username=ghost"))
                .willReturn(okJson("{\"page\":1,\"per_page\":10,\"total\":0,\"total_pages\":0,\"data\":[]}")));

        assertThat(client.findUser("ghost")).isEmpty();
    }

    @Test
    void picksFirstExactMatchAndIgnoresOthers() {
        wm.stubFor(get(urlEqualTo("/api/article_users?username=epaga")).willReturn(okJson(page(
                "{\"username\":\"EPAGA\",\"about\":\"wrong case\"},"
                        + "{\"username\":\"epaga2\",\"about\":\"other\"},"
                        + "{\"username\":\"epaga\",\"about\":\"first\"},"
                        + "{\"username\":\"epaga\",\"about\":\"second\"}"))));

        assertThat(client.findUser("epaga")).contains(new ArticleUser("epaga", "first"));
    }

    @Test
    void returnsEmptyWhenOnlyNonMatchingUsernames() {
        wm.stubFor(get(urlEqualTo("/api/article_users?username=epaga"))
                .willReturn(okJson(page("{\"username\":\"someoneelse\",\"about\":\"x\"}"))));

        assertThat(client.findUser("epaga")).isEmpty();
    }

    @ParameterizedTest(name = "[{index}] \"{0}\" -> {1}")
    @MethodSource("com.articlesdemo.client.EncodingCases#cases")
    void encodesUsernameExactlyOnce(String username, String expectedOnWire) {
        wm.stubFor(any(anyUrl()).willReturn(okJson(page("{\"username\":\"x\",\"about\":\"y\"}"))));

        client.findUser(username);

        String rawUrl = wm.getAllServeEvents().getFirst().getRequest().getUrl();
        assertThat(rawUrl).isEqualTo("/api/article_users?username=" + expectedOnWire);
    }
}
