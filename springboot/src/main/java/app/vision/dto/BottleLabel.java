package app.vision.dto;

public record BottleLabel(boolean bottle, boolean labelLegible, String englishName, String koreanName, String visibleText) {
}
