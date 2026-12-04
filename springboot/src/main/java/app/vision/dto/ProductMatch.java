package app.vision.dto;

import java.util.List;

public record ProductMatch(boolean automatic, List<ProductLink> products) {
	public record ProductLink(String product, String productUrl) {
	}
}
