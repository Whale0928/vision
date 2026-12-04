package app.vision.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import app.vision.repository.VisionDiagnostics;
import com.fasterxml.jackson.annotation.JsonProperty;

public record AnalysisResult(int status, ProductMatch match, Workflow workflow, String error) {
	@JsonProperty(value = "registrationAvailable", access = JsonProperty.Access.READ_ONLY)
	public boolean isRegistrationAvailable() {
		if (status != 200 || error != null || match == null || match.automatic() || match.products() == null
			|| workflow == null || workflow.response() == null || workflow.steps() == null) {
			return false;
		}
		var label = workflow.response().parsedLabel();
		String outcome = match.products().isEmpty() ? "NO_MATCH" : "CANDIDATES";
		return label != null && label.bottle() && label.labelLegible() && workflow.steps().reversed().stream()
			.filter(step -> step.kind() == VisionDiagnostics.Kind.CATALOG)
			.findFirst()
			.map(step -> step.data() != null && outcome.equals(step.data().path("outcome").asString("")))
			.orElse(false);
	}

	public record Workflow(UUID runId, Request request, Response response, Search search, List<VisionDiagnostics.Entry> steps,
		PhotoDecision decision) {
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
