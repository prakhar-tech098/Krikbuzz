package com.krikbuzz.backend.ai;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/matches/{id}/ask")
@RequiredArgsConstructor
public class AskController {

    private final AskMatchService askMatchService;

    @PostMapping
    public AskResponse ask(@PathVariable String id, @Valid @RequestBody AskRequest request) {
        return askMatchService.ask(id, request.question());
    }
}