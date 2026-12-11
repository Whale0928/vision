package app.vision.service;

import app.vision.dto.AnalysisResult.Search;
import app.vision.dto.ProductMatch;
import app.vision.dto.ProductMatch.ProductLink;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

final class ProductMatcher {
	private static final int MAX_RESULTS = 5;
	private static final int IDENTIFIER_SCORE = 9;
	private static final int LABEL_QUALIFIER_SCORE = 12;
	private static final Set<String> CASK_WORDS = Set.of("cask", "wood", "finish");

	private ProductMatcher() {}

	static ProductMatch rank(Search search, List<CatalogProduct> products) {
		var evidence = search.evidence();
		var name = search.nameTerms() == null ? Set.<String>of() : Set.copyOf(search.nameTerms());
		boolean named = name.stream().anyMatch(LabelEvidence::identityWord);
		var identified = new HashSet<>(name);
		if (evidence != null) {
			identified.addAll(evidence.caskTerms());
			identified.addAll(evidence.releaseTerms());
		}
		var label = new HashSet<>(named ? name : search.normalizedTerms());
		label.addAll(identified);
		var edition = evidence == null ? List.<String>of() : evidence.editionTerms();
		label.addAll(edition);
		var visible = Set.copyOf(search.normalizedTerms());
		boolean canConfirm = named && evidence != null && !evidence.conflicting() && identified.containsAll(edition);
		var ranked = products.stream().map(product -> score(search, name, identified, label, visible, canConfirm, product))
			.filter(Objects::nonNull)
			.sorted(Comparator.comparing(Match::ageCompatible).reversed()
				.thenComparing(Comparator.comparingInt(Match::score).reversed())
				.thenComparingLong(match -> match.product().id()))
			.limit(MAX_RESULTS).toList();
		if (ranked.isEmpty()) return new ProductMatch(false, List.of());

		var best = ranked.getFirst();
		var choices = best.ageCompatible() ? ranked.stream().filter(Match::ageCompatible).toList() : ranked;
		boolean automatic = best.complete() && (choices.size() == 1 || choices.get(1).score() < best.score());
		return new ProductMatch(automatic, (automatic ? List.of(best) : choices).stream()
			.map(match -> match.product().toLink()).toList());
	}

	private static Match score(Search search, Set<String> name, Set<String> identified, Set<String> label, Set<String> visible,
		boolean canConfirm, CatalogProduct product) {
		var english = LabelEvidence.tokens(product.english());
		var korean = LabelEvidence.tokens(product.korean());
		int englishScore = nameScore(label, visible, english);
		int koreanScore = nameScore(label, visible, korean);
		int nameScore = Math.max(englishScore, koreanScore);
		if (nameScore <= 0) return null;

		var source = search.evidence();
		var target = LabelEvidence.catalogIdentifiers(product.english(), product.korean(), product.age());
		String batch = source == null ? null : source.batchNumber();
		String cask = source == null ? null : source.caskNumber();
		if (conflict(batch, target.batchNumber()) || conflict(cask, target.caskNumber())) return null;

		var candidateWords = new HashSet<>(english);
		candidateWords.addAll(korean);
		Integer vintage = source == null ? null : source.vintageYear();
		boolean sameVintage = vintage != null && vintage.equals(target.vintageYear());
		boolean sameRelease = source != null && !source.releaseTerms().isEmpty() && candidateWords.containsAll(source.releaseTerms());
		boolean sameCask = source != null && matchesCask(source.caskTerms(), candidateWords, product.cask());
		if (sameVintage) candidateWords.add(vintage.toString());
		if (sameCask) candidateWords.addAll(source.caskTerms());

		boolean ageCompatible = !conflict(search.ageYears(), target.ageYears());
		boolean fullName = (englishScore > 0 && identified.containsAll(english)) || (koreanScore > 0 && identified.containsAll(korean));
		boolean complete = canConfirm && fullName && !target.conflicting()
			&& candidateWords.containsAll(name)
			&& Objects.equals(search.ageYears(), target.ageYears()) && Objects.equals(batch, target.batchNumber())
			&& Objects.equals(cask, target.caskNumber()) && Objects.equals(vintage, target.vintageYear())
			&& (source.caskTerms().isEmpty() || sameCask) && (source.releaseTerms().isEmpty() || sameRelease);
		int score = nameScore + identifierScore(search.ageYears(), target.ageYears())
			+ identifierScore(batch, target.batchNumber()) + identifierScore(cask, target.caskNumber())
			+ identifierScore(vintage, target.vintageYear())
			+ (sameCask ? LABEL_QUALIFIER_SCORE : 0) + (sameRelease ? LABEL_QUALIFIER_SCORE : 0);
		return new Match(product, score, complete, ageCompatible);
	}

	private static boolean matchesCask(List<String> labelCask, Set<String> title, String catalogCask) {
		var qualifiers = labelCask.stream().filter(word -> !CASK_WORDS.contains(word)).toList();
		if (qualifiers.isEmpty()) return false;
		if (title.containsAll(qualifiers)) return true;
		var words = new HashSet<>(title);
		words.addAll(LabelEvidence.tokens(catalogCask));
		return words.containsAll(qualifiers);
	}

	private static int nameScore(Set<String> label, Set<String> visible, Set<String> name) {
		if (name.stream().filter(LabelEvidence::identityWord).noneMatch(label::contains)) return 0;
		long matched = name.stream().filter(label::contains).count();
		if (matched < name.size() && name.stream().allMatch(word -> label.contains(word)
			|| (visible.contains(word) && word.codePoints().anyMatch(Character::isLetter)))) {
			return name.size() * 12;
		}
		return (int) (matched * 12 - (name.size() - matched) * 3);
	}

	private static boolean conflict(Object label, Object catalog) {
		return label != null && catalog != null && !label.equals(catalog);
	}

	private static int identifierScore(Object label, Object catalog) {
		return label != null && label.equals(catalog) ? IDENTIFIER_SCORE : 0;
	}

	record CatalogProduct(long id, String english, String korean, String age, String cask) {
		CatalogProduct(long id, String english, String korean, String age) {
			this(id, english, korean, age, null);
		}

		ProductLink toLink() {
			return new ProductLink(korean, "https://bottle-note.com/alcohols/" + id);
		}
	}

	private record Match(CatalogProduct product, int score, boolean complete, boolean ageCompatible) {}
}
