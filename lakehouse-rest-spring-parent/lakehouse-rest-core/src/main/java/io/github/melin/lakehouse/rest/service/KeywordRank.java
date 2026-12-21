package io.github.melin.lakehouse.rest.service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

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
        String n = normalize(name);
        String id = normalize(key);
        if (n.equals(phrase) || id.equals(phrase)) return 7;
        var labels = aliases.isEmpty() ? List.<String>of() : aliases.stream().map(KeywordRank::normalize).toList();
        if (labels.contains(phrase)) return 6;
        if (n.startsWith(phrase) || id.startsWith(phrase)) return 5;
        if (n.contains(phrase) || id.contains(phrase)) return 4;
        for (String label : labels) if (label.contains(phrase)) return 3;
        String text = normalize(description);
        if (text.contains(phrase)) return 2;
        // 单个词已检查所有字段。重复词去重后仍须保留多词查询的匹配语义。
        if (!phrase.contains(" ")) return 0;
        for (String word : words) {
            if (n.contains(word) || id.contains(word) || text.contains(word)) continue;
            if (labels.stream().noneMatch(label -> label.contains(word))) return 0;
        }
        return 1;
    }
}
