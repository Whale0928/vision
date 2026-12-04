package app.vision.service;

import app.vision.dto.ProductMatch;
import app.vision.dto.AnalysisResult;
import app.vision.dto.ProductMatch.ProductLink;
import app.vision.repository.VisionDiagnostics;

import java.sql.DriverManager;
import java.sql.SQLException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ProductLookupService {

	private static final Pattern NUMBER = Pattern.compile("\\d{1,2}");
	private static final Set<String> DESCRIPTORS = Set.of(
		"the", "aged", "year", "years", "old", "single", "malt", "scotch", "whisky", "whiskey",
		"distillery", "since", "established", "estd", "packaging", "구형", "신형");
	private static final int MAX_RESULTS = 5;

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

	public AnalysisResult.Search searchCriteria(String query) {
		var normalized = tokens(query).stream().sorted().toList();
		var terms = normalized.stream().filter(token -> token.length() >= 3 && token.chars().anyMatch(Character::isLetter))
			.sorted(Comparator.comparingInt(String::length).reversed().thenComparing(Comparator.naturalOrder()))
			.limit(8).toList();
		return new AnalysisResult.Search(query, normalized, terms);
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
		String sql = "SELECT id, eng_name, kor_name, age FROM alcohols WHERE deleted_at IS NULL AND (" + predicates + ")";
		if (!lookupSlots.tryAcquire()) {
			throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Catalog lookup is busy");
		}
		long started = System.nanoTime();
		try {
			var candidates = findCandidates(terms, sql);
			long dbTime = (System.nanoTime() - started) / 1_000_000;
			var result = rank(Set.copyOf(search.normalizedTerms()), candidates);
			var links = result.products().stream().map(ProductLink::productUrl).toList();
			String outcome = result.automatic() ? "제품 확정" : links.isEmpty() ? "일치 없음" : "후보 표시";
			diagnostics.record(runId, VisionDiagnostics.Kind.CATALOG,
				"개발 DB · 조회 %d ms · 검색어 %d개 · 검토한 제품 %d건 · 후보 %d개 · %s%s".formatted(
					dbTime, terms.size(), candidates.size(), links.size(), outcome,
					links.isEmpty() ? "" : " · 제품 번호 " + links.stream().map(link -> link.substring(link.lastIndexOf('/') + 1)).toList()),
				new CatalogTrace(result.automatic() ? "MATCH" : links.isEmpty() ? "NO_MATCH" : "CANDIDATES", 1,
					search.query().length(), terms.size(), dbTime, candidates.size(), links, sql, null, null));
			return result;
		} catch (SQLException failure) {
			long dbTime = (System.nanoTime() - started) / 1_000_000;
			diagnostics.record(runId, VisionDiagnostics.Kind.CATALOG,
				"개발 DB · 조회 실패 · %d ms · SQL 상태 %s · 오류 코드 %d".formatted(dbTime, failure.getSQLState(), failure.getErrorCode()),
				new CatalogTrace("FAILED", 1, search.query().length(), terms.size(), dbTime, 0, List.of(),
					sql, failure.getSQLState(), failure.getErrorCode()));
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Development catalog unavailable");
		} finally {
			lookupSlots.release();
		}
	}

	private List<CatalogProduct> findCandidates(List<String> terms, String sql) throws SQLException {
		try (var connection = DriverManager.getConnection(url, username, password)) {
			connection.setReadOnly(true);
			try (var statement = connection.prepareStatement(sql)) {
				int param = 1;
				for (String term : terms) {
					statement.setString(param++, term);
					statement.setString(param++, term);
				}
				statement.setQueryTimeout(4);
				try (var result = statement.executeQuery()) {
					List<CatalogProduct> products = new ArrayList<>();
					while (result.next()) {
						products.add(new CatalogProduct(result.getLong("id"), result.getString("eng_name"),
							result.getString("kor_name"), result.getString("age")));
					}
					return products;
				}
			}
		}
	}

	static ProductMatch rank(Set<String> label, List<CatalogProduct> products) {
		var ranked = products.stream().map(product -> score(label, product)).filter(match -> match.score() > 0)
			.sorted(Comparator.comparingInt(Match::score).reversed().thenComparingLong(match -> match.product().id()))
			.limit(MAX_RESULTS).toList();
		if (ranked.isEmpty()) {
			return new ProductMatch(false, List.of());
		}
		var best = ranked.getFirst();
		boolean automatic = best.complete() && (ranked.size() == 1 || ranked.get(1).score() < best.score());
		var choices = automatic ? List.of(best) : ranked;
		return new ProductMatch(automatic, choices.stream().map(match -> match.product().toLink()).toList());
	}

	private static Match score(Set<String> label, CatalogProduct product) {
		Set<String> english = tokens(product.english());
		Set<String> korean = tokens(product.korean());
		Set<String> name = matchCount(label, korean) > matchCount(label, english) ? korean : english;
		long matched = matchCount(label, name);
		if (matched == 0) {
			return new Match(product, 0, false);
		}
		String age = product.age();
		boolean hasAge = age != null && NUMBER.matcher(age).matches();
		boolean ageMatched = hasAge && label.contains(age);
		long words = name.stream().filter(token -> !NUMBER.matcher(token).matches()).count();
		boolean complete = label.containsAll(name) && (!hasAge || ageMatched);
		int score = (int) (matched * 12 - (words - matched) * 3);
		return new Match(product, score + (ageMatched ? 9 : 0) - (hasAge && !ageMatched ? 5 : 0), complete);
	}

	private static long matchCount(Set<String> label, Set<String> name) {
		return name.stream().filter(word -> !NUMBER.matcher(word).matches()).filter(label::contains).count();
	}

	static Set<String> tokens(String raw) {
		String clean = Normalizer.normalize(raw.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
			.replaceAll("\\p{M}", "").replaceAll("\\d+(?:[.,]\\d+)?\\s*%", " ");
		return Arrays.stream(Normalizer.normalize(clean, Normalizer.Form.NFC)
				.replaceAll("(?<=\\d)\\s*(?:yo|년)(?=\\b|\\s|$)", " ").split("[^\\p{L}\\p{N}]+"))
			.filter(word -> word.length() > 1 && !DESCRIPTORS.contains(word)).collect(Collectors.toSet());
	}

	record CatalogTrace(String outcome, Integer attempt, int labelLength, int termCount, long dbMs, int rowCount,
		List<String> productLinks, String sqlTemplate, String sqlState, Integer dbErrorCode) {}

	record CatalogProduct(long id, String english, String korean, String age) {
		ProductLink toLink() {
			return new ProductLink(korean, "https://bottle-note.com/alcohols/" + id);
		}
	}

	record Match(CatalogProduct product, int score, boolean complete) {
	}

}
