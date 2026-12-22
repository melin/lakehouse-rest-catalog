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
        // 常见 ASCII 标识符没有兼容字符和空白，无需正则及 Unicode 规范化。
        if (printableToken(value)) return value.toLowerCase(Locale.ROOT);
        String normalized = Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        return SPACES.matcher(normalized).replaceAll(" ").strip();
    }

    private static boolean printableToken(String value) {
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c <= ' ' || c >= 127) return false;
        }
        return true;
    }

    boolean empty() {
        return phrase.isEmpty();
    }

    boolean qualified() {
        return phrase.contains(".");
    }

    /** 只有完整短语命中名称或路径时，得分才不依赖注释。分词命中仍可能被注释提升。 */
    int scoreWithoutDescription(String name, String key) {
        return directScore(normalize(name), normalize(key));
    }

    private int directScore(String n, String id) {
        if (n.equals(phrase) || id.equals(phrase)) return 7;
        if (n.startsWith(phrase) || id.startsWith(phrase)) return 5;
        if (n.contains(phrase) || id.contains(phrase)) return 4;
        return 0;
    }

    int score(String name, String key, String description) {
        if (phrase.isEmpty()) return 1;
        String n = normalize(name);
        String id = normalize(key);
        int direct = directScore(n, id);
        if (direct > 0) return direct;
        String text = normalize(description);
        if (text.contains(phrase)) return 2;
        // 单个词已检查所有字段。重复词去重后仍须保留多词查询的匹配语义。
        if (!phrase.contains(" ")) return 0;
        for (String word : words) {
            if (!n.contains(word) && !id.contains(word) && !text.contains(word)) return 0;
        }
        return 1;
    }
}
