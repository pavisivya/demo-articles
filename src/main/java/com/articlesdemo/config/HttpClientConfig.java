package com.articlesdemo.config;

import java.net.http.HttpClient;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.DefaultUriBuilderFactory;

@Configuration(proxyBeanMethods = false)
public class HttpClientConfig {

    @Bean
    RestClient upstreamRestClient(RestClient.Builder builder, UpstreamProperties props) {
        return createRestClient(builder, props);
    }

    /** Virtual-thread executor used to fan out upstream calls. Concurrency is capped separately. */
    @Bean(destroyMethod = "close")
    ExecutorService upstreamExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    /**
     * Builds the upstream client. URI variables are encoded with {@code TEMPLATE_AND_VALUES},
     * so each value passed as a template variable is strictly encoded exactly once (Design §4.1).
     */
    public static RestClient createRestClient(RestClient.Builder builder, UpstreamProperties props) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(props.connectTimeout())
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(props.readTimeout());

        DefaultUriBuilderFactory uriFactory = new DefaultUriBuilderFactory(props.baseUrl());
        uriFactory.setEncodingMode(DefaultUriBuilderFactory.EncodingMode.TEMPLATE_AND_VALUES);

        return builder
                .uriBuilderFactory(uriFactory)
                .requestFactory(requestFactory)
                .build();
    }
}
