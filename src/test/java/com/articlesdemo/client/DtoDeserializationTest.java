package com.articlesdemo.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class DtoDeserializationTest {

    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void parsesArticlesPageWithNullsAndUnknownFields() throws Exception {
        String json = """
                {"page":2,"per_page":10,"total":13,"total_pages":2,"data":[
                  {"title":"A Title","url":"http://x","author":"epaga","num_comments":3,"story_id":null,
                   "story_title":null,"story_url":null,"parent_id":null,"created_at":1234},
                  {"title":null,"story_title":"Story Only","author":"epaga"},
                  {"author":"epaga"}
                ]}""";

        PagedResponse<Article> page = mapper.readValue(json, new TypeReference<>() {});

        assertThat(page.page()).isEqualTo(2);
        assertThat(page.perPage()).isEqualTo(10);
        assertThat(page.total()).isEqualTo(13);
        assertThat(page.totalPages()).isEqualTo(2);
        assertThat(page.data()).containsExactly(
                new Article("A Title", null, "epaga"),
                new Article(null, "Story Only", "epaga"),
                new Article(null, null, "epaga"));
    }

    @Test
    void parsesArticleUsersPage() throws Exception {
        String json = """
                {"page":1,"per_page":10,"total":1,"total_pages":1,"data":[
                  {"id":1,"username":"epaga","about":"Java dev","submitted":654,"updated_at":"2019-08-29",
                   "submission_count":5,"comment_count":10,"created_at":1}
                ]}""";

        PagedResponse<ArticleUser> page = mapper.readValue(json, new TypeReference<>() {});

        assertThat(page.data()).containsExactly(new ArticleUser("epaga", "Java dev"));
    }

    @Test
    void nullOrMissingDataBecomesEmptyList() throws Exception {
        PagedResponse<Article> nullData = mapper.readValue(
                "{\"page\":1,\"per_page\":10,\"total\":0,\"total_pages\":0,\"data\":null}", new TypeReference<>() {});
        PagedResponse<Article> missingData = mapper.readValue(
                "{\"page\":1,\"per_page\":10,\"total\":0,\"total_pages\":0}", new TypeReference<>() {});

        assertThat(nullData.data()).isEmpty();
        assertThat(missingData.data()).isEmpty();
    }

    @Test
    void nullElementsInDataAreDropped() throws Exception {
        PagedResponse<Article> page = mapper.readValue(
                "{\"page\":1,\"per_page\":10,\"total\":1,\"total_pages\":1,\"data\":[null,{\"title\":\"T\"}]}",
                new TypeReference<>() {});

        assertThat(page.data()).containsExactly(new Article("T", null, null));
    }
}
