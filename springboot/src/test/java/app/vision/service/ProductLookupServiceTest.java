package app.vision.service;

import app.vision.dto.AnalysisResult.Search;
import app.vision.dto.BottleLabel;
import app.vision.dto.ProductMatch;
import app.vision.repository.VisionDiagnostics;
import app.vision.service.ProductMatcher.CatalogProduct;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.ai.converter.BeanOutputConverter;

class ProductLookupServiceTest {
	private static final String TEST_URL = "jdbc:test:catalog";

	private final List<CatalogProduct> catalog = List.of(
		new CatalogProduct(247, "Glenfiddich 12yo (Old Packaging)", "글렌피딕 12년 (구형)", "12"),
		new CatalogProduct(8840, "Glenfiddich 12yo", "글렌피딕 12년", "12"),
		new CatalogProduct(5527, "Glenfiddich 12yo Triple Oak", "글렌피딕 12년 트리플 오크", "12"));

	@Test
	void 라벨에_제품명이_모두_있으면_제품을_확정한다() {
		var lookup = ProductMatcher.rank(
			LabelEvidence.search(label("GLENFIDDICH 12 YEAR OLD TRIPLE OAK", "", "")), catalog);
		assertTrue(lookup.automatic());
		assertEquals(List.of(new ProductMatch.ProductLink("글렌피딕 12년 트리플 오크", "https://bottle-note.com/alcohols/5527")),
			lookup.products());
	}

	@Test
	void 글렌피딕_십이년만_읽으면_후보를_표시한다() {
		var lookup = ProductMatcher.rank(LabelEvidence.search(label("GLENFIDDICH 12 YEAR OLD", "", "")), catalog);
		assertFalse(lookup.automatic());
		assertEquals(3, lookup.products().size());
	}

	@Test
	void 숫자만_있거나_카탈로그와_다른_글자는_결과를_반환하지_않는다() {
		for (var text : List.of("12 40%", "QZXJZQZ")) {
			var lookup = ProductMatcher.rank(LabelEvidence.search(label(text, "", "")), catalog);
			assertFalse(lookup.automatic());
			assertTrue(lookup.products().isEmpty());
		}
	}

	@Test
	void 한_자리_숙성_연수로_제품을_좁히고_라벨_설명은_검색_조건에서_제외한다() {
		var products = List.of(
			new CatalogProduct(272, "Glenallachie 30yo", "글렌알라키 30년", "30"),
			new CatalogProduct(279, "GlenAllachie 8yo", "글렌알라키 8년", "8"),
			new CatalogProduct(449, "Aberlour 12yo Non Chill Filtered", "아벨라워 12년 논칠 필터드", "12"),
			new CatalogProduct(5424, "GlenAllachie 8yo Scottish Virgin Oak Finish", "글렌알라키 8년 스코티쉬 버진 오크", "8"));
		var search = LabelEvidence.search(label("The GlenAllachie 8-Year-Old", "글렌알라키 8년",
			"THE GLENALLACHIE; AGED 8 YEARS; NON CHILL FILTERED; 46% alc/vol"));
		assertEquals(8, search.ageYears());
		assertEquals(List.of("glenallachie", "글렌알라키"), search.queryTerms());
		assertEquals(List.of(new ProductMatch.ProductLink("글렌알라키 8년", "https://bottle-note.com/alcohols/279")),
			ProductMatcher.rank(search, products).products());
	}

	@Test
	void 카탈로그_조회에_이름과_숙성_연수를_함께_전달한다() throws SQLException {
		var connection = mock(Connection.class);
		var statement = mock(PreparedStatement.class);
		when(connection.prepareStatement(contains("TRIM(age) IN (?, ?)"))).thenReturn(statement);
		var product = new CatalogProduct(279, "GlenAllachie 8yo", "글렌알라키 8년", null, "Oloroso Sherry");
		var row = catalogRow(product);
		when(statement.executeQuery()).thenReturn(row);

		try (var driver = mockStatic(DriverManager.class)) {
			driver.when(() -> DriverManager.getConnection(TEST_URL, "", "")).thenReturn(connection);
			var service = new ProductLookupService(TEST_URL, "", "", mock(VisionDiagnostics.class));
			var label = new BottleLabel(true, true, "GlenAllachie 8yo", "", "", "Oloroso Sherry Cask", "", "");
			var match = service.lookup(UUID.randomUUID(), service.searchCriteria(label));

			assertTrue(match.automatic());
			assertEquals(List.of(product.toLink()), match.products());
			verify(statement).setString(1, "glenallachie");
			verify(statement).setString(2, "glenallachie");
			verify(statement).setString(3, "8");
			verify(statement).setString(4, "08");
			verify(connection).prepareStatement(anyString());
		}
	}

	@Test
	void 이름과_연수가_같아도_캐스크로_제품을_구분한다() {
		var px = new CatalogProduct(1, "GlenAllachie 8yo", "글렌알라키 8년", "8", "PX Sherry");
		var oloroso = new CatalogProduct(2, "GlenAllachie 8yo", "글렌알라키 8년", "8", "Oloroso Sherry");
		var search = LabelEvidence.search(new BottleLabel(true, true, "GlenAllachie 8yo", "",
			"AGED 8 YEARS · OLOROSO SHERRY CASK", "Oloroso Sherry Cask", "", ""));

		var result = ProductMatcher.rank(search, List.of(px, oloroso));
		assertTrue(result.automatic());
		assertEquals(List.of(oloroso.toLink()), result.products());
		assertFalse(ProductMatcher.rank(search, List.of(px)).automatic());
	}

	@Test
	void 판독한_새_에디션_이름으로_일반판과_한정판을_구분한다() {
		var standard = new CatalogProduct(1, "GlenAllachie 8yo", "글렌알라키 8년", "8");
		var special = new CatalogProduct(2, "GlenAllachie 8yo Echoes of Alba", "글렌알라키 8년 에코즈 오브 알바", "8");
		var search = LabelEvidence.search(new BottleLabel(true, true, "GlenAllachie 8yo", "", "ECHOES OF ALBA",
			"", "Echoes of Alba", ""));

		var result = ProductMatcher.rank(search, List.of(standard, special));
		assertTrue(result.automatic());
		assertEquals(List.of(special.toLink()), result.products());
		assertFalse(ProductMatcher.rank(search, List.of(standard)).automatic());

		var rawOnly = LabelEvidence.search(label("GlenAllachie 8yo", "", "ECHOES OF ALBA"));
		var candidates = ProductMatcher.rank(rawOnly, List.of(standard, special));
		assertFalse(candidates.automatic());
		assertEquals(special.toLink(), candidates.products().getFirst());
	}

	@Test
	void 빈티지를_숙성_연수와_병입_연도와_구분한다() {
		var bottled = new CatalogProduct(1, "GlenAllachie 8yo Bottled 2008", "글렌알라키 8년", "8");
		var vintage = new CatalogProduct(2, "GlenAllachie 8yo Distilled 2008", "글렌알라키 8년 2008년 증류", "8");
		var search = LabelEvidence.search(new BottleLabel(true, true, "GlenAllachie 8yo", "",
			"DISTILLED 2008 · BOTTLED 2016", "", "", "2008"));

		assertEquals(8, search.ageYears());
		assertEquals(2008, search.evidence().vintageYear());
		var result = ProductMatcher.rank(search, List.of(bottled, vintage));
		assertTrue(result.automatic());
		assertEquals(List.of(vintage.toLink()), result.products());
		assertFalse(ProductMatcher.rank(search, List.of(bottled)).automatic());

		var conflicting = LabelEvidence.search(new BottleLabel(true, true, "GlenAllachie 8yo", "",
			"VINTAGE 2007", "", "", "2008"));
		assertFalse(ProductMatcher.rank(conflicting, List.of(vintage)).automatic());
		assertNull(LabelEvidence.search(label("GlenAllachie 8yo", "", "ESTD 2008 · BOTTLED 2016")).evidence().vintageYear());
	}

	@Test
	void 모델_응답에_캐스크_에디션_빈티지를_담고_기존_응답도_읽는다() {
		var converter = new BeanOutputConverter<>(BottleLabel.class);
		var modelLabel = converter.convert("""
			{"bottle":true,"labelLegible":true,"englishName":"GlenAllachie 8yo","koreanName":"",
			"visibleText":"OLOROSO CASK, ECHOES OF ALBA, VINTAGE 2008",
			"caskText":"Oloroso Cask","editionText":"Echoes of Alba","vintageText":"2008"}
			""");
		var oldLabel = JsonMapper.builder().build().readValue("""
			{"bottle":true,"labelLegible":true,"englishName":"GlenAllachie 8yo","koreanName":"","visibleText":""}
			""", BottleLabel.class);

		var properties = JsonMapper.builder().build().readTree(converter.getJsonSchema()).path("properties");
		assertTrue(properties.has("caskText"));
		assertTrue(properties.has("editionText"));
		assertTrue(properties.has("vintageText"));
		assertEquals("Oloroso Cask", modelLabel.caskText());
		assertEquals("Echoes of Alba", modelLabel.editionText());
		assertEquals("2008", modelLabel.vintageText());
		assertNull(oldLabel.editionText());
	}

	@Test
	void 연수로_좁힌_후보가_없으면_이름으로_다시_조회한다() throws SQLException {
		var connection = mock(Connection.class);
		var byAge = mock(PreparedStatement.class);
		var byName = mock(PreparedStatement.class);
		when(connection.prepareStatement(contains("TRIM(age) IN (?, ?)"))).thenReturn(byAge);
		when(connection.prepareStatement(endsWith("(LOCATE(?, eng_name) > 0 OR LOCATE(?, kor_name) > 0))")))
			.thenReturn(byName);
		var empty = mock(ResultSet.class);
		when(byAge.executeQuery()).thenReturn(empty);
		var otherAge = new CatalogProduct(18, "GlenAllachie 18yo", "글렌알라키 18년", "18");
		var row = catalogRow(otherAge);
		when(byName.executeQuery()).thenReturn(row);

		try (var driver = mockStatic(DriverManager.class)) {
			driver.when(() -> DriverManager.getConnection(TEST_URL, "", "")).thenReturn(connection);
			var service = new ProductLookupService(TEST_URL, "", "", mock(VisionDiagnostics.class));
			var match = service.lookup(UUID.randomUUID(), service.searchCriteria(label("GlenAllachie 8yo", "", "")));

			assertFalse(match.automatic());
			assertEquals(List.of(otherAge.toLink()), match.products());
			verify(byAge).executeQuery();
			verify(byName).executeQuery();
		}
	}

	@Test
	void 캐스크_표기가_다른_같은_연산을_구분한다() {
		var products = List.of(
			new CatalogProduct(279, "GlenAllachie 8yo", "글렌알라키 8년", "8"),
			new CatalogProduct(600, "GlenAllachie 8yo Oloroso Sherry Cask", "글렌알라키 8년 올로로소 셰리 캐스크", "8"),
			new CatalogProduct(601, "GlenAllachie 8yo Pedro Ximénez Sherry Cask", "글렌알라키 8년 PX 쉐리 캐스크", "8"));
		var match = ProductMatcher.rank(LabelEvidence.search(label("GLENALLACHIE 8YO PX SHERRY CASK",
			"글렌알라키 8년 PX 셰리 캐스크", "")), products);
		assertTrue(match.automatic());
		assertEquals("https://bottle-note.com/alcohols/601", match.products().getFirst().productUrl());
	}

	@Test
	void 도수와_배치와_빈티지와_충돌하는_연산은_숙성_연수로_확정하지_않는다() {
		for (var visible : List.of("BATCH 8; 46% ALC/VOL; DISTILLED 2012", "AGED 8 YEARS; AGED 12 YEARS")) {
			var search = LabelEvidence.search(label("Glenfiddich", "", visible));
			assertNull(search.ageYears());
			assertFalse(ProductMatcher.rank(search, catalog).automatic());
		}
	}

	@Test
	void 원문에만_피니시가_있으면_일반판을_확정하지_않고_피니시_후보를_앞에_둔다() {
		var products = List.of(
			new CatalogProduct(279, "GlenAllachie 8yo", "글렌알라키 8년", "8"),
			new CatalogProduct(5424, "GlenAllachie 8yo Scottish Virgin Oak Finish",
				"글렌알라키 8년 스코티쉬 버진 오크 피니시", "8"));
		var search = LabelEvidence.search(label("The GlenAllachie 8 Year Old", "글렌알라키 8년",
			"AGED 8 YEARS; SCOTTISH VIRGIN OAK FINISH"));

		var result = ProductMatcher.rank(search, products);
		assertFalse(result.automatic());
		assertEquals("https://bottle-note.com/alcohols/5424", result.products().getFirst().productUrl());
	}

	@Test
	void 제품명에_캐스크_표기만_있으면_원문에서_검색어를_찾는다() {
		var search = LabelEvidence.search(label("Sherry Cask", "", "GLENALLACHIE; AGED 8 YEARS"));
		var product = new CatalogProduct(279, "GlenAllachie 8yo", "글렌알라키 8년", "8");
		var result = ProductMatcher.rank(search, List.of(product));

		assertEquals(List.of("glenallachie"), search.queryTerms());
		assertFalse(result.automatic());
		assertEquals(List.of(product.toLink()), result.products());
		assertEquals(List.of("isle", "jura"), LabelEvidence.search(label("Isle of Jura", "", "")).queryTerms());
	}

	@Test
	void 카탈로그에_없는_피니시나_한영_제품명_충돌이_있으면_확정하지_않는다() {
		var products = List.of(
			new CatalogProduct(279, "GlenAllachie 8yo", "글렌알라키 8년", "8"),
			new CatalogProduct(1, "Macallan 8yo Sherry Cask", "맥캘란 8년 셰리 캐스크", "8"));
		for (var input : List.of(label("GlenAllachie 8yo Madeira Finish", "", ""),
			label("GlenAllachie 8yo", "", "MATURED IN A SAUTERNES CASK"),
			label("GlenAllachie 8yo", "맥캘란 8년 셰리 캐스크", ""))) {
			var result = ProductMatcher.rank(LabelEvidence.search(input), products);
			assertFalse(result.automatic());
			assertFalse(result.products().isEmpty());
		}
	}

	@Test
	void 배치와_캐스크_번호를_항목별로_비교한다() {
		var exact = new CatalogProduct(2, "GlenAllachie 8yo Batch 2 Cask 17", "글렌알라키 8년 배치 2 캐스크 17", "8");
		var swapped = new CatalogProduct(1, "GlenAllachie 8yo Batch 17 Cask 2", "글렌알라키 8년 배치 17 캐스크 2", "8");
		var search = LabelEvidence.search(label("GlenAllachie 8yo Batch No. 02 Cask #17", "", ""));

		assertEquals("2", search.evidence().batchNumber());
		assertEquals("17", search.evidence().caskNumber());
		assertTrue(ProductMatcher.rank(search, List.of(swapped)).products().isEmpty());
		var result = ProductMatcher.rank(search, List.of(swapped, exact));
		assertTrue(result.automatic());
		assertEquals(List.of(exact.toLink()), result.products());
	}

	@Test
	void 연수가_충돌하거나_다르면_관련_제품을_후보로_남긴다() {
		var conflicting = LabelEvidence.search(label("GlenAllachie 8yo", "", " ".repeat(480) + "AGED 12 YEARS"));
		var noAge = new CatalogProduct(279, "GlenAllachie", "글렌알라키", null);
		assertNull(conflicting.ageYears());
		assertTrue(conflicting.evidence().conflicting());
		assertFalse(ProductMatcher.rank(conflicting, List.of(noAge)).automatic());

		var aged = new CatalogProduct(272, "GlenAllachie 30yo", "글렌알라키 30년", null);
		for (var name : List.of("GlenAllachie", "GlenAllachie 8yo")) {
			var result = ProductMatcher.rank(LabelEvidence.search(label(name, "", "")), List.of(aged));
			assertFalse(result.automatic());
			assertEquals(List.of(aged.toLink()), result.products());
		}
		assertTrue(ProductMatcher.rank(LabelEvidence.search(label("GlenAllachie 30yo", "", "")), List.of(aged)).automatic());
	}

	@Test
	void 기존_히스토리의_검색_조건을_읽을_수_있다() {
		var mapper = JsonMapper.builder().build();
		var original = mapper.readValue("""
			{"query":"GlenAllachie 8yo","normalizedTerms":["glenallachie"],"queryTerms":["glenallachie"]}
			""", Search.class);
		var withAge = mapper.readValue("""
			{"query":"GlenAllachie 8yo","normalizedTerms":["glenallachie"],"queryTerms":["glenallachie"],
			"nameTerms":["glenallachie"],"ageYears":8}
			""", Search.class);

		assertEquals(List.of("glenallachie"), original.queryTerms());
		assertEquals(8, withAge.ageYears());
		assertNull(original.evidence());
		assertNull(withAge.evidence());
	}

	private static BottleLabel label(String english, String korean, String text) {
		return new BottleLabel(true, true, english, korean, text);
	}

	private static ResultSet catalogRow(CatalogProduct product) throws SQLException {
		var result = mock(ResultSet.class);
		when(result.next()).thenReturn(true, false);
		when(result.getLong("id")).thenReturn(product.id());
		when(result.getString("eng_name")).thenReturn(product.english());
		when(result.getString("kor_name")).thenReturn(product.korean());
		when(result.getString("age")).thenReturn(product.age());
		when(result.getString("cask")).thenReturn(product.cask());
		return result;
	}
}
