package io.github.melin.lakehouse.rest.service;

import static org.junit.jupiter.api.Assertions.*;

import io.github.melin.lakehouse.rest.support.SchemaColumns;
import java.util.StringJoiner;
import org.junit.jupiter.api.Test;

class SearchSchemaTextTests {
    @Test void onlyTopLevelTextAndSameCommentPrecedence() {
        String schema = """
                {"fields":[
                  {"name":"a","description":"优先","doc":"备用","type":{"fields":[{"name":"secret"}]}},
                  {"doc":"备用","name":"b","description":"  "},
                  {"name":"c","description":42,"doc":"备用"},
                  {"name":"d","comment":"不是列注释","type":["int"]},
                  null,{},{"name":""}
                ],"metadata":{"comment":"嵌套注释"},"comment":"表注释"}
                """;
        assertEquals("表注释", SearchSchemaText.comment(schema));
        var expected = SchemaColumns.parse(schema);
        var actual = SearchSchemaText.columns(schema);
        assertEquals(4, actual.size());
        assertNull(expected.get(3).type());
        for (int i = 0; i < expected.size(); i++) {
            assertEquals(expected.get(i).name(), actual.get(i).name());
            assertEquals(expected.get(i).comment(), actual.get(i).comment());
        }
    }

    @Test void truncatedDocumentDoesNotReturnPartialFields() {
        assertTrue(SearchSchemaText.columns("{\"fields\":[{\"name\":\"secret\"},").isEmpty());
        assertTrue(SearchSchemaText.columns("{\"fields\":{}}").isEmpty());
        assertEquals("", SearchSchemaText.comment("{\"comment\":42}"));
    }

    @Test void lastColumnSurvivesWideProjection() {
        var fields = new StringJoiner(",", "{\"fields\":[", "]}");
        for (int i = 0; i < 4096; i++) fields.add("{\"name\":\"field_" + i + "\"}");
        var columns = SearchSchemaText.columns(fields.toString());
        assertEquals(4096, columns.size());
        assertEquals("field_4095", columns.get(4095).name());
    }
}
