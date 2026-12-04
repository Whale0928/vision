package app.vision.repository;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class VisionDiagnostics {
	private static final Logger log = LoggerFactory.getLogger(VisionDiagnostics.class);

	private final Connection sqlite;
	private final JsonMapper json;

	VisionDiagnostics(JsonMapper json) throws SQLException {
		this.json = json;
		this.sqlite = DriverManager.getConnection("jdbc:sqlite::memory:");
		try (var statement = sqlite.createStatement()) {
			statement.executeUpdate("""
				CREATE TABLE diagnostics (
					id INTEGER PRIMARY KEY,
					received_at TEXT NOT NULL,
					run_id TEXT NOT NULL,
					kind TEXT NOT NULL,
					message TEXT NOT NULL,
					payload TEXT NOT NULL
				)
				""");
			statement.executeUpdate("CREATE UNIQUE INDEX once_per_run ON diagnostics(run_id) WHERE kind = 'RUN'");
		}
		log.info("진단 기록을 SQLite 메모리 DB에 저장합니다.");
	}

	public synchronized void record(UUID runId, Kind kind, String message, Object payload) {
		var body = json.writeValueAsString(payload);
		try (var insert = sqlite.prepareStatement("""
			INSERT OR IGNORE INTO diagnostics(received_at, run_id, kind, message, payload) VALUES (?, ?, ?, ?, ?)
			""")) {
			insert.setString(1, Instant.now().toString());
			insert.setString(2, runId.toString());
			insert.setString(3, kind.name());
			insert.setString(4, message);
			insert.setString(5, body);
			if (insert.executeUpdate() == 0) return;
			try (var trim = sqlite.createStatement()) {
				trim.executeUpdate("DELETE FROM diagnostics WHERE id <= (SELECT MAX(id) - 5000 FROM diagnostics)");
			}
		} catch (SQLException error) {
			log.error("[{}] SQLite에 진단 기록을 저장하지 못했습니다. 종류={}", runId, kind, error);
			throw new IllegalStateException("Diagnostic write failed", error);
		}
		log.info("[실행 {}] {}", runId.toString().substring(0, 8), message);
	}

	public synchronized List<Entry> latest(Kind kind, UUID runId, int limit) throws SQLException {
		String sql = "SELECT received_at, run_id, kind, message, payload FROM diagnostics WHERE 1 = 1"
			+ (kind == null ? "" : " AND kind = ?")
			+ (runId == null ? "" : " AND run_id = ?") + " ORDER BY id DESC LIMIT ?";
		try (var select = sqlite.prepareStatement(sql)) {
			int param = 1;
			if (kind != null) select.setString(param++, kind.name());
			if (runId != null) select.setString(param++, runId.toString());
			select.setInt(param, limit);
			List<Entry> entries = new ArrayList<>();
			try (var rows = select.executeQuery()) {
				while (rows.next()) {
					entries.add(new Entry(Instant.parse(rows.getString("received_at")),
						UUID.fromString(rows.getString("run_id")), Kind.valueOf(rows.getString("kind")),
						rows.getString("message"), json.readTree(rows.getString("payload"))));
				}
			}
			return entries;
		}
	}

	@PreDestroy
	synchronized void close() throws SQLException {
		sqlite.close();
	}

	public enum Kind { RUN, BROWSER, DECISION, VISION, CATALOG }
	public record Entry(Instant receivedAt, UUID runId, Kind kind, String message, JsonNode data) {}
}
