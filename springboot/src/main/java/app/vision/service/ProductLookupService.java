package app.vision.service;

import app.vision.dto.AnalysisResult;
import app.vision.dto.BottleLabel;
import app.vision.dto.ProductMatch;
import app.vision.dto.ProductMatch.ProductLink;
import app.vision.repository.VisionDiagnostics;
import app.vision.service.ProductMatcher.CatalogProduct;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Semaphore;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProductLookupService {
	// Some catalog records only include the age in the display name.
	private static final String AGE_PREDICATE =
		" AND (TRIM(age) IN (?, ?) OR age IS NULL OR TRIM(age) NOT REGEXP '^(0?[1-9]|[1-9][0-9])$')";

	private final String url;
	private final String username;
	private final String password;
	private final VisionDiagnostics diagnostics;
	private final Semaphore lookupSlots = new Semaphore(4);

	ProductLookupService(@Value("${vision.catalog.jdbc-url:}") String url,
		@Value("${vision.catalog.username:}") String username, @Value("${vision.catalog.password:}") String password,
		VisionDiagnostics diagnostics) {
		this.url = url;
		this.username = username;
		this.password = password;
		this.diagnostics = diagnostics;
	}

	public AnalysisResult.Search searchCriteria(BottleLabel label) {
		return LabelEvidence.search(label);
	}

	public ProductMatch lookup(UUID runId, AnalysisResult.Search search) {
		List<String> terms = search.queryTerms();
		if (terms.isEmpty()) {
			diagnostics.record(runId, VisionDiagnostics.Kind.CATALOG, "개발 DB · 검색에 쓸 낱말이 없어 조회를 건너뛰었습니다",
				new CatalogTrace("SKIPPED", 1, search.query().length(), 0, 0, 0, List.of(), null, null, null));
			return new ProductMatch(false, List.of());
		}
		if (url.isBlank()) {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Development catalog unavailable");
		}
		String predicates = String.join(" OR ", Collections.nCopies(terms.size(),
			"(LOCATE(?, eng_name) > 0 OR LOCATE(?, kor_name) > 0)"));
		String nameSql = "SELECT id, eng_name, kor_name, age, cask FROM alcohols WHERE deleted_at IS NULL AND (" + predicates + ")";
		Integer ageYears = search.ageYears();
		String sql = ageYears == null ? nameSql : nameSql + AGE_PREDICATE;
		if (!lookupSlots.tryAcquire()) {
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Catalog lookup is busy");
		}
		long started = System.nanoTime();
		int attempt = 1;
		try (var connection = DriverManager.getConnection(url, username, password)) {
			connection.setReadOnly(true);
			var candidates = findCandidates(connection, sql, terms, ageYears);
			long dbTime = (System.nanoTime() - started) / 1_000_000;
			var result = ProductMatcher.rank(search, candidates);
			if (ageYears != null && result.products().isEmpty()) {
				attempt = 2;
				sql = nameSql;
				long retryStarted = System.nanoTime();
				candidates = findCandidates(connection, sql, terms, null);
				dbTime += (System.nanoTime() - retryStarted) / 1_000_000;
				result = ProductMatcher.rank(search, candidates);
			}
			var links = result.products().stream().map(ProductLink::productUrl).toList();
			String outcome = result.automatic() ? "제품 확정" : links.isEmpty() ? "일치 없음" : "후보 표시";
			diagnostics.record(runId, VisionDiagnostics.Kind.CATALOG,
				"개발 DB · 조회 %d ms · 검색어 %d개 · 검토한 제품 %d건 · 후보 %d개 · %s%s".formatted(
					dbTime, terms.size(), candidates.size(), links.size(), outcome,
					links.isEmpty() ? "" : " · 제품 번호 " + links.stream().map(link -> link.substring(link.lastIndexOf('/') + 1)).toList()),
				new CatalogTrace(result.automatic() ? "MATCH" : links.isEmpty() ? "NO_MATCH" : "CANDIDATES", attempt,
					search.query().length(), terms.size(), dbTime, candidates.size(), links, sql, null, null));
			return result;
		} catch (SQLException failure) {
			long dbTime = (System.nanoTime() - started) / 1_000_000;
			diagnostics.record(runId, VisionDiagnostics.Kind.CATALOG,
				"개발 DB · 조회 실패 · %d ms · SQL 상태 %s · 오류 코드 %d".formatted(dbTime, failure.getSQLState(), failure.getErrorCode()),
				new CatalogTrace("FAILED", attempt, search.query().length(), terms.size(), dbTime, 0, List.of(),
					sql, failure.getSQLState(), failure.getErrorCode()));
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Development catalog unavailable");
		} finally {
			lookupSlots.release();
		}
	}

	private List<CatalogProduct> findCandidates(Connection connection, String sql, List<String> terms, Integer ageYears)
		throws SQLException {
		try (var statement = connection.prepareStatement(sql)) {
			int param = 1;
			for (String term : terms) {
				statement.setString(param++, term);
				statement.setString(param++, term);
			}
			if (ageYears != null) {
				String age = ageYears.toString();
				statement.setString(param++, age);
				statement.setString(param, age.length() == 1 ? "0" + age : age);
			}
			statement.setQueryTimeout(4);
			try (var result = statement.executeQuery()) {
				List<CatalogProduct> products = new ArrayList<>();
				while (result.next()) {
					products.add(new CatalogProduct(result.getLong("id"), result.getString("eng_name"),
						result.getString("kor_name"), result.getString("age"), result.getString("cask")));
				}
				return products;
			}
		}
	}

	record CatalogTrace(String outcome, Integer attempt, int labelLength, int termCount, long dbMs, int rowCount,
		List<String> productLinks, String sqlTemplate, String sqlState, Integer dbErrorCode) {}

}
