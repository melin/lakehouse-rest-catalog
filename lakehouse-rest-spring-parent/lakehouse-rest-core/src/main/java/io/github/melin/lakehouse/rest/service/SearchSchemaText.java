package io.github.melin.lakehouse.rest.service;

import io.github.melin.lakehouse.rest.scan.ScanColumn;
import io.github.melin.lakehouse.rest.support.Json;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;

/** 搜索只用顶层名称和注释。跳过类型、选项及子字段，避免宽表构造整棵 JSON 树。 */
final class SearchSchemaText {
    private SearchSchemaText() {}

    record Projection(String comment, List<ScanColumn> columns) {}

    static String comment(String doc) {
        return read(doc, false).comment();
    }

    static List<ScanColumn> columns(String doc) {
        return read(doc, true).columns();
    }

    /** 综合搜索一次读取表注释和字段。表名搜索跳过字段数组。 */
    static Projection read(String doc, boolean columns) {
        try (var parser = Json.parser(doc)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) return new Projection("", List.of());
            String comment = null;
            var result = new ArrayList<ScanColumn>();
            for (String key; (key = parser.nextName()) != null; ) {
                var token = parser.nextToken();
                if ("comment".equals(key)) comment = text(parser);
                if (columns && "fields".equals(key)) {
                    result.clear();
                    if (token == JsonToken.START_ARRAY) {
                        while (parser.nextToken() != JsonToken.END_ARRAY) {
                            if (parser.currentToken() == JsonToken.START_OBJECT) field(parser, result);
                            else parser.skipChildren();
                        }
                        continue;
                    }
                }
                parser.skipChildren();
            }
            return new Projection(comment == null ? "" : comment, List.copyOf(result));
        } catch (tools.jackson.core.JacksonException invalid) {
            // 不允许截断的文档留下可搜索的部分字段。
            if (!columns) throw invalid;
            return new Projection("", List.of());
        }
    }

    private static void field(JsonParser parser, List<ScanColumn> result) {
        String name = null, description = null, doc = null;
        for (String key; (key = parser.nextName()) != null; ) {
            parser.nextToken();
            switch (key) {
                case "name" -> name = parser.getValueAsString("");
                case "description" -> description = text(parser);
                case "doc" -> doc = text(parser);
                default -> { }
            }
            parser.skipChildren();
        }
        if (name == null || name.isEmpty()) return;
        String comment = description == null || description.isBlank() ? doc : description;
        result.add(new ScanColumn(name, null, comment == null || comment.isBlank() ? null : comment));
    }

    private static String text(JsonParser parser) {
        return parser.currentToken() == JsonToken.VALUE_STRING ? parser.getString() : null;
    }
}
