package app.vision.repository;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import app.vision.dto.AnalysisResult;
import app.vision.dto.BottleLabel;
import app.vision.dto.ProductMatch.ProductLink;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class VisionHistory {
	private final Connection sqlite;
	private final JsonMapper json;

	VisionHistory(JsonMapper json, @Value("${vision.history.database:.data/vision-history.sqlite}") String database)
		throws IOException, SQLException {
		this.json = json;
		if (!database.equals(":memory:")) {
			Files.createDirectories(Path.of(database).toAbsolutePath().getParent());
		}
		sqlite = DriverManager.getConnection("jdbc:sqlite:" + database);
		try (var statement = sqlite.createStatement()) {
			statement.execute("PRAGMA secure_delete = ON");
			statement.execute("PRAGMA busy_timeout = 5000");
			statement.executeUpdate("""
				CREATE TABLE IF NOT EXISTS history (
					run_id TEXT PRIMARY KEY,
					started_at_ms INTEGER NOT NULL,
					summary TEXT NOT NULL,
					analysis TEXT NOT NULL,
					photo BLOB NOT NULL,
					browser_trace TEXT
				)
				""");
			statement.executeUpdate("""
				CREATE TABLE IF NOT EXISTS registration_requests (
					run_id TEXT PRIMARY KEY,
					requested_at_ms INTEGER NOT NULL,
					label TEXT NOT NULL,
					photo BLOB NOT NULL
				)
				""");
		} catch (SQLException failure) {
			sqlite.close();
			throw failure;
		}
	}

	public synchronized void save(UUID id, Instant started, String source, long elapsedMs, byte[] photo, AnalysisResult result)
		throws SQLException {
		var products = result.match().products();
		var status = result.error() != null ? "FAILED" : products.isEmpty() ? "NO_MATCH"
			: result.match().automatic() ? "MATCH" : "CANDIDATES";
		var summary = new Summary(id, started, source, status, elapsedMs, products);
		try (var insert = sqlite.prepareStatement("""
			INSERT INTO history(run_id, started_at_ms, summary, analysis, photo)
			VALUES (?, ?, ?, ?, ?) ON CONFLICT(run_id) DO NOTHING
			""")) {
			insert.setString(1, id.toString());
			insert.setLong(2, started.toEpochMilli());
			insert.setString(3, json.writeValueAsString(summary));
			insert.setString(4, json.writeValueAsString(result));
			insert.setBytes(5, photo);
			insert.executeUpdate();
		}
	}

	public synchronized void saveBrowserTrace(UUID id, Object run, List<JsonNode> events) throws SQLException {
		try (var update = sqlite.prepareStatement("UPDATE history SET browser_trace = ? WHERE run_id = ?")) {
			update.setString(1, json.writeValueAsString(new BrowserTrace(json.valueToTree(run), events)));
			update.setString(2, id.toString());
			update.executeUpdate();
		}
	}

	public synchronized List<Summary> list() throws SQLException {
		try (var query = sqlite.createStatement();
			var rows = query.executeQuery("SELECT summary FROM history ORDER BY started_at_ms DESC, rowid DESC")) {
			List<Summary> records = new ArrayList<>();
			while (rows.next()) {
				records.add(json.readValue(rows.getString(1), Summary.class));
			}
			return records;
		}
	}

	public synchronized Detail detail(UUID id) throws SQLException {
		try (var query = sqlite.prepareStatement("SELECT summary, analysis, browser_trace FROM history WHERE run_id = ?")) {
			query.setString(1, id.toString());
			try (var row = query.executeQuery()) {
				if (!row.next()) return null;
				var summary = json.readValue(row.getString(1), Summary.class);
				var result = json.readValue(row.getString(2), AnalysisResult.class);
				String trace = row.getString(3);
				return new Detail(summary, result, trace == null ? null : json.readValue(trace, BrowserTrace.class));
			}
		}
	}

	public synchronized byte[] photo(UUID id) throws SQLException {
		try (var query = sqlite.prepareStatement("SELECT photo FROM history WHERE run_id = ?")) {
			query.setString(1, id.toString());
			try (var row = query.executeQuery()) {
				return row.next() ? row.getBytes(1) : null;
			}
		}
	}

	public synchronized void delete(UUID id) throws SQLException {
		try (var delete = sqlite.prepareStatement("DELETE FROM history WHERE run_id = ?")) {
			delete.setString(1, id.toString());
			delete.executeUpdate();
		}
	}

	public synchronized RegistrationAttempt requestRegistration(UUID id) throws SQLException {
		var existing = registration(id);
		if (existing != null) return new RegistrationAttempt(true, existing);

		var detail = detail(id);
		if (detail == null) return new RegistrationAttempt(false, null);
		if (!detail.analysis().isRegistrationAvailable()) return new RegistrationAttempt(true, null);

		// Copy the photo into the request so a search history deletion cannot remove its evidence.
		try (var insert = sqlite.prepareStatement("""
			INSERT INTO registration_requests (run_id, requested_at_ms, label, photo)
			SELECT run_id, ?, ?, photo FROM history WHERE run_id = ?
			ON CONFLICT(run_id) DO NOTHING
			""")) {
			insert.setLong(1, Instant.now().toEpochMilli());
			insert.setString(2, json.writeValueAsString(detail.analysis().workflow().response().parsedLabel()));
			insert.setString(3, id.toString());
			insert.executeUpdate();
		}
		var stored = registration(id);
		return new RegistrationAttempt(stored != null, stored);
	}

	public synchronized List<RegistrationRequest> registrations() throws SQLException {
		try (var query = sqlite.createStatement();
			var rows = query.executeQuery("""
				SELECT run_id, requested_at_ms, label FROM registration_requests ORDER BY requested_at_ms DESC, rowid DESC
				""")) {
			List<RegistrationRequest> requests = new ArrayList<>();
			while (rows.next()) {
				requests.add(new RegistrationRequest(UUID.fromString(rows.getString(1)), Instant.ofEpochMilli(rows.getLong(2)),
					json.readValue(rows.getString(3), BottleLabel.class)));
			}
			return requests;
		}
	}

	public synchronized RegistrationRequest registration(UUID id) throws SQLException {
		try (var query = sqlite.prepareStatement("SELECT requested_at_ms, label FROM registration_requests WHERE run_id = ?")) {
			query.setString(1, id.toString());
			try (var row = query.executeQuery()) {
				return row.next() ? new RegistrationRequest(id, Instant.ofEpochMilli(row.getLong(1)),
					json.readValue(row.getString(2), BottleLabel.class)) : null;
			}
		}
	}

	public synchronized byte[] registrationPhoto(UUID id) throws SQLException {
		try (var query = sqlite.prepareStatement("SELECT photo FROM registration_requests WHERE run_id = ?")) {
			query.setString(1, id.toString());
			try (var row = query.executeQuery()) {
				return row.next() ? row.getBytes(1) : null;
			}
		}
	}

	@PreDestroy
	synchronized void close() throws SQLException {
		sqlite.close();
	}

	public record Summary(UUID id, Instant date, String source, String status, long durationMs, List<ProductLink> products) {}
	public record Detail(Summary summary, AnalysisResult analysis, BrowserTrace browser) {}
	public record BrowserTrace(JsonNode run, List<JsonNode> events) {}
	public record RegistrationRequest(UUID id, Instant requestedAt, BottleLabel label) {}
	public record RegistrationAttempt(boolean analysisExists, RegistrationRequest request) {}
}
