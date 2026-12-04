package app.vision.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import app.vision.dto.AnalysisResult;
import app.vision.repository.VisionHistory;
import app.vision.service.VisionAnalysisService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
class VisionImageController {
	private static final Logger log = LoggerFactory.getLogger(VisionImageController.class);

	private final VisionAnalysisService analysis;
	private final VisionHistory history;

	VisionImageController(VisionAnalysisService analysis, VisionHistory history) {
		this.analysis = analysis;
		this.history = history;
	}

	@PostMapping(path = "/vision/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	ResponseEntity<AnalysisResult> analyze(@RequestParam UUID runId, @RequestParam MultipartFile photo,
		@RequestParam(defaultValue = "GALLERY") VisionRunLogController.Source source) throws IOException, SQLException {
		var started = Instant.now();
		long timer = System.nanoTime();
		byte[] image = photo.getBytes();
		if (image.length < 4 || image[0] != (byte) 0xFF || image[1] != (byte) 0xD8 || image[2] != (byte) 0xFF) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A JPEG photo is required");
		}
		var result = analysis.findProduct(runId, image);
		boolean saved = true;
		try {
			history.save(runId, started, source.name(), (System.nanoTime() - timer) / 1_000_000, image, result);
		} catch (SQLException failure) {
			saved = false;
			log.error("[실행 {}] 공유 히스토리를 저장하지 못했습니다.", runId, failure);
		}
		return ResponseEntity.status(result.status()).header("X-Vision-History-Saved", Boolean.toString(saved)).body(result);
	}
}
