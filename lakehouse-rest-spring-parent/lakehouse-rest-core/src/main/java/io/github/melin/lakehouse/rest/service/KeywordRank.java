package io.github.melin.lakehouse.rest.service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/** 先比较完整查询，再比较全部词项。按字面量处理标点，不解释通配符。 */
final class KeywordRank {
    private static final Pattern SPACES = Pattern.compile("(?U)\\s+");
    private final String phrase;
    private final List<String> words;

    KeywordRank(String query) {
        phrase = normalize(query);
        words = Arrays.stream(phrase.split(" ")).distinct().toList();
    }

    private static String normalize(String value) {
        if (value == null) return "";
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return SPACES.matcher(normalized).replaceAll(" ").strip();
    }

    boolean empty() {
        return phrase.isEmpty();
    }

    boolean qualified() {
        return phrase.contains(".");
    }

    int definition(BusinessSemanticService.Version version) {
        var d = version.definition();
        return score(d.name(), version.key(), d.aliases(), d.description());
    }

    int score(String name, String key, List<String> aliases, String description) {
        if (phrase.isEmpty()) return 1;
        var names = Stream.of(name, key).map(KeywordRank::normalize).toList();
        var labels = aliases.stream().map(KeywordRank::normalize).toList();
        String text = normalize(description);
        if (names.contains(phrase)) return 7;
        if (labels.contains(phrase)) return 6;
        if (names.stream().anyMatch(n -> n.startsWith(phrase))) return 5;
        if (names.stream().anyMatch(n -> n.contains(phrase))) return 4;
        if (labels.stream().anyMatch(n -> n.contains(phrase))) return 3;
        if (text.contains(phrase)) return 2;
        String all = String.join(" ", names) + " " + String.join(" ", labels) + " " + text;
        return words.stream().allMatch(all::contains) ? 1 : 0;
    }
}
