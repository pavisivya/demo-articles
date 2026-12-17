package com.articlesdemo.service;

import com.articlesdemo.client.Article;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Pure business rules for building an author's history (Design §6):
 * <ol>
 *   <li>{@code about} first, unless blank;</li>
 *   <li>then, for each article in page order: {@code title}, else {@code story_title}, else skip.</li>
 * </ol>
 * "Blank" means null, empty or whitespace-only. Values are kept as returned (not trimmed).
 */
@Component
public class HistoryAssembler {

    public List<String> assemble(String about, List<List<Article>> pagesInOrder) {
        List<String> history = new ArrayList<>();
        if (!isBlank(about)) {
            history.add(about);
        }
        for (List<Article> page : pagesInOrder) {
            for (Article article : page) {
                if (!isBlank(article.title())) {
                    history.add(article.title());
                } else if (!isBlank(article.storyTitle())) {
                    history.add(article.storyTitle());
                }
            }
        }
        return history;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
