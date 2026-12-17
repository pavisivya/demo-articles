package com.articlesdemo.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    private String run(MockHttpServletRequest request, AtomicReference<String> mdcDuringRequest) throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, new MockFilterChain() {
            @Override
            public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
                mdcDuringRequest.set(MDC.get(RequestIdFilter.MDC_KEY));
            }
        });
        return response.getHeader(RequestIdFilter.HEADER);
    }

    @Test
    void generatesIdWhenMissingAndClearsMdcAfterwards() throws Exception {
        AtomicReference<String> mdc = new AtomicReference<>();

        String header = run(new MockHttpServletRequest("GET", "/x"), mdc);

        assertThat(header).isNotBlank().isEqualTo(mdc.get());
        assertThat(MDC.get(RequestIdFilter.MDC_KEY)).isNull();
    }

    @Test
    void reusesWellFormedInboundId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(RequestIdFilter.HEADER, "abc-123_X.y");
        AtomicReference<String> mdc = new AtomicReference<>();

        assertThat(run(request, mdc)).isEqualTo("abc-123_X.y");
        assertThat(mdc.get()).isEqualTo("abc-123_X.y");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "has space", "line\nbreak", "<script>",
            "0123456789012345678901234567890123456789012345678901234567890123456789"})
    void replacesMalformedInboundId(String inbound) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/x");
        request.addHeader(RequestIdFilter.HEADER, inbound);

        assertThat(run(request, new AtomicReference<>())).isNotEqualTo(inbound).matches("[0-9a-f-]{36}");
    }
}
