package com.articlesdemo.api;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.articlesdemo.client.UpstreamException;
import com.articlesdemo.client.UpstreamTimeoutException;
import com.articlesdemo.service.AuthorHistoryService;
import com.articlesdemo.service.AuthorNotFoundException;
import java.net.URI;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(AuthorHistoryController.class)
class AuthorHistoryControllerTest {

    private static final String URL = "/api/v1/authors/{username}/history";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private AuthorHistoryService service;

    @Test
    void returnsBareJsonArray() throws Exception {
        when(service.getHistory("epaga")).thenReturn(List.of("About", "T1", "T2"));

        mvc.perform(get(URL, "epaga"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().json("[\"About\",\"T1\",\"T2\"]", true));
    }

    @Test
    void returnsEmptyArray() throws Exception {
        when(service.getHistory("quiet")).thenReturn(List.of());

        mvc.perform(get(URL, "quiet"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]", true));
    }

    @Test
    void encodedPathIsDecodedOnce() throws Exception {
        when(service.getHistory("john doe")).thenReturn(List.of("ok"));

        mvc.perform(get(URI.create("/api/v1/authors/john%20doe/history")))
                .andExpect(status().isOk())
                .andExpect(content().json("[\"ok\"]"));
        verify(service).getHistory("john doe");
    }

    @Test
    void percentEncodedPercentIsNotDoubleDecoded() throws Exception {
        when(service.getHistory("a%20b")).thenReturn(List.of("ok"));

        mvc.perform(get(URI.create("/api/v1/authors/a%2520b/history"))).andExpect(status().isOk());
        verify(service).getHistory("a%20b");
    }

    @Test
    void blankUsernameIsBadRequest() throws Exception {
        mvc.perform(get(URI.create("/api/v1/authors/%20%20/history")))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        verify(service, never()).getHistory(anyString());
    }

    @Test
    void usernameWithSlashIsRejectedWithoutServerError() throws Exception {
        mvc.perform(get(URI.create("/api/v1/authors/a/b/history"))).andExpect(status().isNotFound());
        verify(service, never()).getHistory(anyString());
    }

    @Test
    void notFoundIsProblemDetail404() throws Exception {
        when(service.getHistory("ghost")).thenThrow(new AuthorNotFoundException("ghost"));

        mvc.perform(get(URL, "ghost"))
                .andExpect(status().isNotFound())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.title").value("Author not found"))
                .andExpect(jsonPath("$.username").value("ghost"))
                .andExpect(jsonPath("$.instance").value("/api/v1/authors/ghost/history"));
    }

    @Test
    void upstreamFailureIs502WithoutInternalDetails() throws Exception {
        when(service.getHistory("epaga"))
                .thenThrow(new UpstreamException("GET http://internal-host/secret returned 500", null));

        mvc.perform(get(URL, "epaga"))
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.title").value("Upstream failure"))
                .andExpect(jsonPath("$.detail").value(containsString("retry later")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("internal-host"))));
    }

    @Test
    void upstreamTimeoutIs504() throws Exception {
        when(service.getHistory("epaga")).thenThrow(new UpstreamTimeoutException("slow", null));

        mvc.perform(get(URL, "epaga"))
                .andExpect(status().isGatewayTimeout())
                .andExpect(jsonPath("$.title").value("Upstream timeout"));
    }
}
