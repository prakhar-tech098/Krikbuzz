package com.krikbuzz.backend.chat;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/matches/{id}/chat")
@RequiredArgsConstructor
public class ChatController {

    public record ChatMessagesResponse(List<ChatMessageResponse> messages) {
    }

    private final ChatService chatService;

    @PostMapping
    public ResponseEntity<ChatMessageResponse> send(@PathVariable String id,
                                                    @Valid @RequestBody ChatMessageRequest request,
                                                    @AuthenticationPrincipal UserDetails principal) {
        ChatMessageResponse response = chatService.send(id, principal.getUsername(), request.text());
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ChatMessagesResponse recent(@PathVariable String id,
                                       @RequestParam(defaultValue = "50") int limit) {
        return new ChatMessagesResponse(chatService.getRecent(id, limit));
    }
}