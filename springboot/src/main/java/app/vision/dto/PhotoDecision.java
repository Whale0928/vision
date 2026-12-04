package app.vision.dto;

import java.util.Map;

public record PhotoDecision(String model, String prompt, String requestId, long elapsedMs, String choice,
	Double confidence, Map<String, Double> probabilities, Integer inputTokens, String error) {}
