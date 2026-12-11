package app.vision.dto;

public record BottleLabel(boolean bottle, boolean labelLegible, String englishName, String koreanName, String visibleText,
	String caskText, String editionText, String vintageText) {

	public BottleLabel(boolean bottle, boolean labelLegible, String englishName, String koreanName, String visibleText) {
		this(bottle, labelLegible, englishName, koreanName, visibleText, null, null, null);
	}
}
