package app.vision.service;

import app.vision.dto.ProductMatch;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class ProductLookupServiceTest {

	private final List<ProductLookupService.CatalogProduct> catalog = List.of(
		new ProductLookupService.CatalogProduct(247, "Glenfiddich 12yo (Old Packaging)", "글렌피딕 12년 (구형)", "12"),
		new ProductLookupService.CatalogProduct(8840, "Glenfiddich 12yo", "글렌피딕 12년", "12"),
		new ProductLookupService.CatalogProduct(5527, "Glenfiddich 12yo Triple Oak", "글렌피딕 12년 트리플 오크", "12"));

	@Test
	void 라벨에_제품명이_모두_있으면_제품을_확정한다() {
		var lookup = ProductLookupService.rank(
			ProductLookupService.tokens("GLENFIDDICH 12 YEAR OLD\nTRIPLE OAK"), catalog);
		assertTrue(lookup.automatic());
		assertEquals(List.of(new ProductMatch.ProductLink("글렌피딕 12년 트리플 오크", "https://bottle-note.com/alcohols/5527")),
			lookup.products());
	}

	@Test
	void 글렌피딕_십이년만_읽으면_후보를_표시한다() {
		var lookup = ProductLookupService.rank(ProductLookupService.tokens("GLENFIDDICH 12 YEAR OLD"), catalog);
		assertFalse(lookup.automatic());
		assertEquals(3, lookup.products().size());
	}

	@Test
	void 숫자만_있거나_카탈로그와_다른_글자는_결과를_반환하지_않는다() {
		for (var text : List.of("12 40%", "QZXJZQZ")) {
			var lookup = ProductLookupService.rank(ProductLookupService.tokens(text), catalog);
			assertFalse(lookup.automatic());
			assertTrue(lookup.products().isEmpty());
		}
	}
}
