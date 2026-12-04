package app.vision.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import app.vision.repository.VisionDiagnostics;

public record AnalysisResult(int status, ProductMatch match, Workflow workflow, String error) {
	public record Workflow(UUID runId, Request request, Response response, Search search, List<VisionDiagnostics.Entry> steps) {
	}

	public record Request(String model, String endpoint, String prompt, Map<String, Object> outputSchema,
		String imageType, int imageBytes, int maxOutputTokens, boolean store) {
	}

	public record Response(String id, String model, String status, String finishReason, String refusal,
		Usage usage, String output, BottleLabel parsedLabel) {
	}

	public record Usage(Integer inputTokens, Integer outputTokens, Integer totalTokens) {
	}

	public record Search(String query, List<String> normalizedTerms, List<String> queryTerms) {
	}
}
