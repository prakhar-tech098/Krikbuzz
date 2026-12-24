package com.krikbuzz.backend.prediction;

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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/matches/{id}/predictions")
@RequiredArgsConstructor
public class PredictionController {

    public record PredictionsResponse(List<PredictionResponse> predictions) {
    }

    private final PredictionService predictionService;

    @PostMapping
    public ResponseEntity<PredictionResponse> create(@PathVariable String id,
                                                     @Valid @RequestBody PredictionRequest request,
                                                     @AuthenticationPrincipal UserDetails principal) {
        PredictionResponse response = predictionService.submit(id, principal.getUsername(), request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping("/my")
    public PredictionsResponse mine(@PathVariable String id,
                                    @AuthenticationPrincipal UserDetails principal) {
        return new PredictionsResponse(predictionService.getMyPredictions(id, principal.getUsername()));
    }
}