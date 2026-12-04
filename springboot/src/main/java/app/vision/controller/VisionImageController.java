package app.vision.controller;

import java.io.IOException;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;

import app.vision.dto.AnalysisResult;
import app.vision.repository.VisionHistory;
import app.vision.service.VisionAnalysisService;
import app.vision.service.VisionPhotoNormalizer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
class VisionImageController {
	private static final Logger log = LoggerFactory.getLogger(VisionImageController.class);

	private final VisionAnalysisService analysis;
	private final VisionHistory history;
	private final VisionPhotoNormalizer photos;

	VisionImageController(VisionAnalysisService analysis, VisionHistory history, VisionPhotoNormalizer photos) {
		this.analysis = analysis;
		this.history = history;
		this.photos = photos;
	}

	@PostMapping(path = "/vision/photo-preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	ResponseEntity<byte[]> preview(@RequestParam MultipartFile photo) throws IOException {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG)
			.body(photos.normalize(photo.getBytes()));
	}

	@PostMapping(path = "/vision/analyze", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	ResponseEntity<AnalysisResult> analyze(@RequestParam UUID runId, @RequestParam MultipartFile photo,
		@RequestParam(defaultValue = "GALLERY") VisionRunLogController.Source source) throws IOException, SQLException {
		var started = Instant.now();
		long timer = System.nanoTime();
		byte[] image = photos.normalize(photo.getBytes());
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
