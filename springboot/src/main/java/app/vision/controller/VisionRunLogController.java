package app.vision.controller;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import app.vision.repository.VisionDiagnostics;
import app.vision.repository.VisionHistory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/vision/runs")
class VisionRunLogController {
	private static final Logger log = LoggerFactory.getLogger(VisionRunLogController.class);

	private final JsonMapper json;
	private final VisionDiagnostics diagnostics;
	private final VisionHistory history;
	private final byte[] viewToken;

	VisionRunLogController(JsonMapper json, VisionDiagnostics diagnostics, VisionHistory history,
		@Value("${vision.diagnostics.view-token:}") String viewToken) {
		this.json = json;
		this.diagnostics = diagnostics;
		this.history = history;
		this.viewToken = viewToken.getBytes(StandardCharsets.UTF_8);
	}

	@PostMapping
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void append(@RequestBody Run run) {
		if (run.id() == null || run.source() == null || run.status() == null || run.durationMs() == null
			|| !inRange(run.durationMs(), 86_400_000) || run.steps() == null || run.steps().isEmpty()
			|| run.steps().size() > StepId.values().length
			|| run.steps().stream().anyMatch(step -> step == null || step.id() == null || step.status() == null)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid workflow run");
		}
		String result = switch (run.status()) {
			case FAILED -> "실행 중 오류가 발생했습니다";
			case SUCCEEDED -> switch (run.branch()) {
				case MATCH -> "제품 링크를 찾았습니다";
				case CANDIDATES -> "제품 후보를 표시했습니다";
				case NO_MATCH -> "일치하는 제품을 찾지 못했습니다";
				case null -> "실행을 마쳤습니다";
			};
		};
		diagnostics.record(run.id(), VisionDiagnostics.Kind.RUN,
			"%s · %s. 전체 %d ms".formatted(run.source().label, result, run.durationMs()), run);
		try {
			var events = diagnostics.latest(VisionDiagnostics.Kind.BROWSER, run.id(), 24).reversed().stream()
				.map(VisionDiagnostics.Entry::data).toList();
			history.saveBrowserTrace(run.id(), run, events);
		} catch (SQLException failure) {
			log.error("[실행 {}] 공유 히스토리의 브라우저 실행 정보를 저장하지 못했습니다.", run.id(), failure);
		}
	}

	@PostMapping("/events")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void event(@RequestBody BrowserEvent event) {
		if (event.runId() == null || event.source() == null || event.phase() == null || event.elapsedMs() == null
			|| !inRange(event.elapsedMs(), 86_400_000) || !inRange(event.width(), 40_000)
			|| !inRange(event.height(), 40_000) || !inRange(event.httpStatus(), 599)) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid diagnostic event");
		}
		diagnostics.record(event.runId(), VisionDiagnostics.Kind.BROWSER, event.message(), event);
	}

	@GetMapping
	List<LoggedRun> latest(@RequestHeader(name = "X-Vision-Debug-Key", defaultValue = "") String token) throws SQLException {
		requireLocalKey(token);
		return diagnostics.latest(VisionDiagnostics.Kind.RUN, null, 50).stream()
			.map(entry -> new LoggedRun(entry.receivedAt(), json.treeToValue(entry.data(), Run.class))).toList();
	}

	@GetMapping("/diagnostics")
	List<VisionDiagnostics.Entry> details(@RequestHeader(name = "X-Vision-Debug-Key", defaultValue = "") String token,
		@RequestParam(required = false) UUID runId) throws SQLException {
		requireLocalKey(token);
		return diagnostics.latest(null, runId, 150);
	}

	private void requireLocalKey(String token) {
		if (viewToken.length > 0 && !MessageDigest.isEqual(viewToken, token.getBytes(StandardCharsets.UTF_8))) {
			throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		}
	}

	private static boolean inRange(Number value, long max) {
		return value == null || value.longValue() >= 0 && value.longValue() <= max;
	}

	record LoggedRun(Instant receivedAt, Run run) {}

	record Run(UUID id, Source source, Outcome status, Branch branch, Long durationMs, List<Step> steps) {}

	record Step(StepId id, StepStatus status) {}

	record BrowserEvent(UUID runId, Source source, Phase phase, Long elapsedMs, Integer width, Integer height,
		Failure failure, Integer httpStatus) {
		String message() {
			String detail = switch (phase) {
				case START -> "시작";
				case IMAGE_READY -> "이미지 읽음 · 해상도 %d × %d".formatted(width, height);
				case ERROR -> (failure == null ? "알 수 없는 오류" : failure.label)
					+ (httpStatus == null ? "" : " · HTTP " + httpStatus);
			};
			return "%s · %s (시작 후 %d ms)".formatted(source.label, detail, elapsedMs);
		}
	}

	enum Source {
		CAMERA("카메라"), GALLERY("앨범"), SAMPLE("샘플");
		private final String label;
		Source(String label) { this.label = label; }
	}
	enum Outcome { SUCCEEDED, FAILED }
	enum Branch { MATCH, CANDIDATES, NO_MATCH }
	enum StepId { INPUT, VISION, RESULT }
	enum StepStatus { SUCCEEDED, FAILED }
	enum Phase { START, IMAGE_READY, ERROR }
	enum Failure {
		INPUT_FAILED("이미지를 열지 못했습니다"), VISION_FAILED("서버가 사진 분석을 완료하지 못했습니다");
		private final String label;
		Failure(String label) { this.label = label; }
	}
}
