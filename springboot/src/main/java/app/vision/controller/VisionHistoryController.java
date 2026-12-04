package app.vision.controller;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import app.vision.repository.VisionHistory;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/vision/history")
class VisionHistoryController {
	private final VisionHistory history;

	VisionHistoryController(VisionHistory history) {
		this.history = history;
	}

	@GetMapping
	ResponseEntity<List<VisionHistory.Summary>> list() throws SQLException {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.list());
	}

	@GetMapping("/{id}")
	ResponseEntity<VisionHistory.Detail> detail(@PathVariable UUID id) throws SQLException {
		var detail = history.detail(id);
		if (detail == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(detail);
	}

	@GetMapping(path = "/{id}/photo", produces = MediaType.IMAGE_JPEG_VALUE)
	ResponseEntity<byte[]> photo(@PathVariable UUID id) throws SQLException {
		var photo = history.photo(id);
		if (photo == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG).body(photo);
	}

	@DeleteMapping("/{id}")
	ResponseEntity<Void> delete(@PathVariable UUID id) throws SQLException {
		history.delete(id);
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}
}
