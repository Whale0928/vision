package app.vision.controller;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import app.vision.repository.VisionDiagnostics;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class VisionProgressController {

	private final VisionDiagnostics diagnostics;

	VisionProgressController(VisionDiagnostics diagnostics) {
		this.diagnostics = diagnostics;
	}

	@GetMapping("/vision/progress")
	ResponseEntity<List<Stage>> progress(@RequestParam UUID runId) throws SQLException {
		List<Stage> stages = new ArrayList<>();
		for (var entry : diagnostics.latest(null, runId, 24).reversed()) {
			String outcome = entry.data().path("outcome").asString("");
			switch (entry.kind()) {
				case DECISION -> stages.add(switch (outcome) {
					case "START" -> Stage.CHECKING_PHOTO;
					case "FAILED" -> Stage.PHOTO_CHECK_FAILED;
					default -> Stage.PHOTO_CHECKED;
				});
				case VISION -> stages.addAll(switch (outcome) {
					case "START" -> List.of(Stage.READING);
					case "READ" -> List.of(Stage.READ, Stage.SEARCHING);
					case "UNREADABLE" -> List.of(Stage.UNREADABLE);
					case "FAILED" -> List.of(Stage.ANALYSIS_FAILED);
					default -> List.of();
				});
				case CATALOG -> stages.add(switch (outcome) {
					case "FAILED" -> Stage.SEARCH_FAILED;
					case "SKIPPED" -> Stage.UNREADABLE;
					default -> Stage.SEARCHED;
				});
				case RUN, BROWSER -> { }
			}
		}
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(stages.stream().distinct().toList());
	}

	enum Stage { CHECKING_PHOTO, PHOTO_CHECKED, PHOTO_CHECK_FAILED, READING, READ, UNREADABLE, ANALYSIS_FAILED,
		SEARCHING, SEARCHED, SEARCH_FAILED }
}
