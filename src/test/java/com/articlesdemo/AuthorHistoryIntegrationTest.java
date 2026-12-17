package com.articlesdemo;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Full stack: embedded Tomcat -> controller -> service -> real HTTP client -> WireMock. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class AuthorHistoryIntegrationTest {

    @RegisterExtension
    static WireMockExtension wm = WireMockExtension.newInstance()
            .options(wireMockConfig().dynamicPort().usingFilesUnderClasspath("wiremock"))
            .build();

    @DynamicPropertySource
    static void upstream(DynamicPropertyRegistry registry) {
        registry.add("upstream.base-url", wm::baseUrl);
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper mapper;

    private final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void resetStubs() {
        wm.resetAll();
    }

    private HttpResponse<String> call(String rawPath) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + rawPath)).GET().build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static void stubFile(String url, String file) {
        wm.stubFor(get(urlEqualTo(url)).willReturn(aResponse().withStatus(200)
                .withHeader("Content-Type", "application/json").withBodyFile(file)));
    }

    private void stubEpaga() {
        stubFile("/api/article_users?username=epaga", "users-epaga.json");
        for (int p = 1; p <= 3; p++) {
            stubFile("/api/articles?author=epaga&page=" + p + "&per_page=10", "articles-epaga-p" + p + ".json");
        }
    }

    @Test
    void returnsFullHistoryAcrossAllPages() throws Exception {
        stubEpaga();

        HttpResponse<String> response = call("/api/v1/authors/epaga/history");

        assertThat(response.statusCode()).isEqualTo(200);
        List<String> expected = new ArrayList<>();
        expected.add("Java developer / team leader");
        for (int i = 1; i <= 8; i++) {
            expected.add("Title " + i);
        }
        expected.add("Story 9");
        for (int i = 11; i <= 18; i++) {
            expected.add("Title " + i);
        }
        expected.addAll(List.of("Story 19", "Title 21", "Story 22"));
        assertThat(mapper.readValue(response.body(), String[].class)).containsExactlyElementsOf(expected);

        wm.verify(1, getRequestedFor(urlPathEqualTo("/api/article_users")));
        wm.verify(3, getRequestedFor(urlPathEqualTo("/api/articles")));
    }

    @Test
    void unknownAuthorIs404() throws Exception {
        stubFile("/api/article_users?username=ghost", "users-empty.json");
        stubFile("/api/articles?author=ghost&page=1&per_page=10", "articles-empty.json");

        HttpResponse<String> response = call("/api/v1/authors/ghost/history");

        assertThat(response.statusCode()).isEqualTo(404);
        JsonNode problem = mapper.readTree(response.body());
        assertThat(problem.get("title").asText()).isEqualTo("Author not found");
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                ct -> assertThat(ct).startsWith("application/problem+json"));
    }

    @Test
    void persistentUpstreamErrorIs502AfterRetries() throws Exception {
        stubFile("/api/article_users?username=epaga", "users-epaga.json");
        wm.stubFor(get(urlEqualTo("/api/articles?author=epaga&page=1&per_page=10")).willReturn(aResponse().withStatus(500)));

        HttpResponse<String> response = call("/api/v1/authors/epaga/history");

        assertThat(response.statusCode()).isEqualTo(502);
        assertThat(response.body()).doesNotContain(wm.baseUrl());
        // application-test.yml: max-attempts = 3
        wm.verify(3, getRequestedFor(urlEqualTo("/api/articles?author=epaga&page=1&per_page=10")));
    }

    @Test
    void encodedUsernameIsPassedUpstreamEncodedOnce() throws Exception {
        stubFile("/api/article_users?username=john%20doe%2Bjr", "users-empty.json");
        wm.stubFor(get(urlEqualTo("/api/articles?author=john%20doe%2Bjr&page=1&per_page=10")).willReturn(aResponse()
                .withHeader("Content-Type", "application/json")
                .withBody("{\"page\":1,\"per_page\":10,\"total\":1,\"total_pages\":1,"
                        + "\"data\":[{\"title\":\"Hello\"}]}")));

        HttpResponse<String> response = call("/api/v1/authors/john%20doe%2Bjr/history");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("[\"Hello\"]");
    }

    @Test
    void encodedSlashInUsernameIsRejectedWithoutServerError() throws Exception {
        HttpResponse<String> response = call("/api/v1/authors/a%2Fb/history");

        assertThat(response.statusCode()).isBetween(400, 499);
        assertThat(wm.getAllServeEvents()).isEmpty();
    }
}
