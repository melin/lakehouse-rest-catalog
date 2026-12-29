package io.github.melin.lakehouse.rest;

import static org.junit.jupiter.api.Assertions.*;

import java.sql.SQLException;
import org.junit.jupiter.api.Test;

class RequestJdbcTraceTests {
    @Test
    void correlatesOnlyTheCurrentRequestAndKeepsRollbackAndDriverErrors() throws Exception {
        try (var pool = new RequestJdbcTrace.MeasuredPool()) {
            pool.setJdbcUrl("jdbc:h2:mem:request_jdbc_trace");
            pool.setMaximumPoolSize(1);
            var trace = RequestJdbcTrace.begin(true);
            try (var connection = pool.getConnection(); var stmt = connection.createStatement()) {
                stmt.execute("create table lakehouse_probe (id int primary key)");
                connection.setAutoCommit(false);
                try (var insert = connection.prepareStatement("insert into lakehouse_probe values (?)")) {
                    insert.setInt(1, 1);
                    assertEquals(1, insert.executeUpdate());
                    assertThrows(SQLException.class, insert::executeUpdate);
                }
                connection.rollback();
            } finally {
                trace.finish();
            }
            var row = new RequestJdbcTrace.Row(null, trace);
            assertTrue(row.sql() > 0 && row.control() > 0);
            assertTrue(row.tx() > 0 && row.tx() <= row.held());
            assertTrue(row.held() + row.waitNs() <= trace.service);
            long before = row.sql();
            try (var connection = pool.getConnection(); var stmt = connection.createStatement();
                    var rows = stmt.executeQuery("select count(*) from lakehouse_probe")) {
                assertTrue(rows.next());
                assertEquals(0, rows.getInt(1));
            }
            assertEquals(before, row.sql());
            var next = RequestJdbcTrace.begin(true);
            try (var connection = pool.getConnection(); var stmt = connection.createStatement()) {
                stmt.execute("select 1");
            } finally {
                next.finish();
            }
            var other = new RequestJdbcTrace.Row(null, next);
            assertTrue(other.sql() > 0);
            assertEquals(0, other.tx());
            assertEquals(before, row.sql());
        }
    }
}
