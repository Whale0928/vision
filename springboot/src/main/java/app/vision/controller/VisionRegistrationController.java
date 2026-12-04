package app.vision.controller;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import app.vision.repository.VisionHistory;
import app.vision.repository.VisionHistory.RegistrationRequest;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/vision/registration-requests")
class VisionRegistrationController {
	private final VisionHistory history;

	VisionRegistrationController(VisionHistory history) {
		this.history = history;
	}

	@GetMapping
	ResponseEntity<List<RegistrationRequest>> list() throws SQLException {
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(history.registrations());
	}

	@PutMapping("/{id}")
	ResponseEntity<RegistrationRequest> request(@PathVariable UUID id) throws SQLException {
		var attempt = history.requestRegistration(id);
		if (!attempt.analysisExists()) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		if (attempt.request() == null) throw new ResponseStatusException(HttpStatus.CONFLICT);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(attempt.request());
	}

	@GetMapping("/{id}")
	ResponseEntity<RegistrationRequest> detail(@PathVariable UUID id) throws SQLException {
		var registration = history.registration(id);
		if (registration == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(registration);
	}

	@GetMapping(path = "/{id}/photo", produces = MediaType.IMAGE_JPEG_VALUE)
	ResponseEntity<byte[]> photo(@PathVariable UUID id) throws SQLException {
		var photo = history.registrationPhoto(id);
		if (photo == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_JPEG).body(photo);
	}
}
