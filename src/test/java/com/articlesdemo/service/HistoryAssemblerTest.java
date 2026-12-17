package com.articlesdemo.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.articlesdemo.client.Article;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class HistoryAssemblerTest {

    private final HistoryAssembler assembler = new HistoryAssembler();

    private static Article article(String title, String storyTitle) {
        return new Article(title, storyTitle, "author");
    }

    @Test
    void aboutComesFirstThenTitles() {
        List<String> history = assembler.assemble("About me",
                List.of(List.of(article("T1", null), article("T2", "ignored"))));

        assertThat(history).containsExactly("About me", "T1", "T2");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t\n"})
    void blankAboutIsSkipped(String about) {
        assertThat(assembler.assemble(about, List.of(List.of(article("T1", null))))).containsExactly("T1");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void blankTitleFallsBackToStoryTitle(String title) {
        assertThat(assembler.assemble(null, List.of(List.of(article(title, "Story")))))
                .containsExactly("Story");
    }

    @Test
    void recordIsSkippedWhenTitleAndStoryTitleAreBlank() {
        List<String> history = assembler.assemble(null, List.of(List.of(
                article(null, null), article("", " "), article("  ", null), article("Kept", null))));

        assertThat(history).containsExactly("Kept");
    }

    @Test
    void preservesOrderAcrossPages() {
        List<String> history = assembler.assemble("A", List.of(
                List.of(article("p1-a", null), article(null, "p1-b")),
                List.of(),
                List.of(article("p3-a", null))));

        assertThat(history).containsExactly("A", "p1-a", "p1-b", "p3-a");
    }

    @Test
    void valuesAreNotTrimmed() {
        assertThat(assembler.assemble(" about ", List.of(List.of(article(" title ", null)))))
                .containsExactly(" about ", " title ");
    }

    @Test
    void emptyInputGivesEmptyHistory() {
        assertThat(assembler.assemble(null, List.of())).isEmpty();
    }
}
