package app.vision.service;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import app.vision.client.OpenAiDecisionClient;
import app.vision.client.OpenAiVisionClient;
import app.vision.dto.AnalysisResult;
import app.vision.dto.PhotoDecision;
import app.vision.dto.ProductMatch;
import app.vision.repository.VisionDiagnostics;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class VisionAnalysisService {
	private static final ProductMatch EMPTY_MATCH = new ProductMatch(false, List.of());

	private final ObjectProvider<OpenAiVisionClient> visionProvider;
	private final ObjectProvider<OpenAiDecisionClient> decisionProvider;
	private final ProductLookupService catalog;
	private final VisionDiagnostics diagnostics;
	private final String model;
	private final Semaphore slots = new Semaphore(2);

	VisionAnalysisService(ObjectProvider<OpenAiVisionClient> visionProvider,
		ObjectProvider<OpenAiDecisionClient> decisionProvider, ProductLookupService catalog,
		VisionDiagnostics diagnostics, @Value("${spring.ai.openai.responses.model}") String model) {
		this.visionProvider = visionProvider;
		this.decisionProvider = decisionProvider;
		this.catalog = catalog;
		this.diagnostics = diagnostics;
		this.model = model;
	}

	public AnalysisResult findProduct(UUID runId, byte[] image) throws SQLException {
		var client = visionProvider.getIfAvailable();
		if (client == null) {
			return result(runId, 503, EMPTY_MATCH, null, null, null, null, "Vision 설정을 확인해 주세요.");
		}
		var request = client.request(image.length);
		if (!slots.tryAcquire()) {
			return result(runId, 429, EMPTY_MATCH, null, null, null, null, "다른 사진을 분석하고 있어요. 잠시 후 다시 시도해 주세요.");
		}

		long started = System.nanoTime();
		PhotoDecision decision = null;
		AnalysisResult.Response response;
		try {
			decision = observeDecision(runId, image);
			started = System.nanoTime();
			trace(runId, "START", image.length, 0, null, "Vision · 사진 분석 시작");
			response = client.analyze(image);
		} catch (RuntimeException failure) {
			String error = failure.getClass().getSimpleName();
			trace(runId, "FAILED", image.length, elapsed(started), error, "Vision · OpenAI 요청 실패 · " + error);
			return result(runId, 502, EMPTY_MATCH, request, null, null, decision, "OpenAI 사진 분석 요청이 실패했습니다.");
		} finally {
			slots.release();
		}

		var label = response.parsedLabel();
		if (label == null) {
			trace(runId, "FAILED", image.length, elapsed(started), null, "Vision · 분석 응답이 비어 있습니다");
			return result(runId, 502, EMPTY_MATCH, request, response, null, decision, "사진 분석 응답에서 라벨 정보를 읽지 못했습니다.");
		}
		boolean readable = label.bottle() && label.labelLegible();
		trace(runId, readable ? "READ" : "UNREADABLE", image.length, elapsed(started), null,
			readable ? "Vision · 라벨 판독 완료" : "Vision · 제품을 식별할 단서가 부족합니다");
		if (!readable) {
			return result(runId, 200, EMPTY_MATCH, request, response, null, decision, null);
		}
		String query = String.join(" ", Objects.toString(label.englishName(), ""), Objects.toString(label.koreanName(), ""),
			Objects.toString(label.visibleText(), "")).strip();
		var search = catalog.searchCriteria(query.substring(0, Math.min(480, query.length())));
		try {
			var match = catalog.lookup(runId, search);
			return result(runId, 200, match, request, response, search, decision, null);
		} catch (ResponseStatusException failure) {
			return result(runId, failure.getStatusCode().value(), EMPTY_MATCH, request, response, search, decision,
				"보틀노트 제품 조회를 완료하지 못했습니다.");
		}
	}

	private AnalysisResult result(UUID runId, int status, ProductMatch match, AnalysisResult.Request request,
		AnalysisResult.Response response, AnalysisResult.Search search, PhotoDecision decision, String error) throws SQLException {
		var steps = diagnostics.latest(null, runId, 24).reversed().stream()
			.filter(entry -> entry.kind() == VisionDiagnostics.Kind.DECISION
				|| entry.kind() == VisionDiagnostics.Kind.VISION || entry.kind() == VisionDiagnostics.Kind.CATALOG).toList();
		return new AnalysisResult(status, match, new AnalysisResult.Workflow(runId, request, response, search, steps, decision), error);
	}

	private PhotoDecision observeDecision(UUID runId, byte[] image) {
		var client = decisionProvider.getIfAvailable();
		if (client == null) return null;

		diagnostics.record(runId, VisionDiagnostics.Kind.DECISION, "Decisions · 사진 적합성 확인 시작", Map.of("outcome", "START"));
		var decision = client.evaluate(image);
		String message = switch (decision.choice()) {
			case "READY" -> "제품 검색 단서가 있는 사진";
			case "NO_BOTTLE" -> "주류 병이 보이지 않는 사진";
			case "UNREADABLE_LABEL" -> "라벨 글자를 읽기 어려운 사진";
			case "UNCERTAIN" -> "판정하기 어려운 사진";
			case null, default -> "사진 적합성 확인 실패";
		};
		diagnostics.record(runId, VisionDiagnostics.Kind.DECISION,
			"Decisions · %s · %d ms · Vision 판독 계속".formatted(message, decision.elapsedMs()),
			Map.of("outcome", decision.error() == null ? "COMPLETE" : "FAILED", "elapsedMs", decision.elapsedMs()));
		return decision;
	}

	private void trace(UUID runId, String outcome, int bytes, long duration, String error, String message) {
		diagnostics.record(runId, VisionDiagnostics.Kind.VISION,
			"%s · %d ms · 사진 %,d바이트".formatted(message, duration, bytes),
			new AnalysisTrace(outcome, model, bytes, duration, error));
	}

	private static long elapsed(long started) {
		return (System.nanoTime() - started) / 1_000_000;
	}

	record AnalysisTrace(String outcome, String model, int imageBytes, long elapsedMs, String error) {}
}
