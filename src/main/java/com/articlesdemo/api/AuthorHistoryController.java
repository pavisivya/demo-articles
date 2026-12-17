package com.articlesdemo.api;

import com.articlesdemo.service.AuthorHistoryService;
import jakarta.validation.constraints.NotBlank;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/authors", produces = MediaType.APPLICATION_JSON_VALUE)
public class AuthorHistoryController {

    private final AuthorHistoryService service;

    public AuthorHistoryController(AuthorHistoryService service) {
        this.service = service;
    }

    /** Returns the author's history as a bare JSON array of strings (Design §4). */
    @GetMapping("/{username}/history")
    public List<String> getAuthorHistory(@PathVariable @NotBlank String username) {
        return service.getHistory(username);
    }
}
