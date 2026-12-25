package io.github.lemnum.finance.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class JdbcSqlGatewayTest {

    private Connection connection;
    private JdbcSqlGateway gateway;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        jdbc.execute("CREATE TABLE t (ID TEXT, Name TEXT, total INTEGER, score REAL)");
        jdbc.update("INSERT INTO t(id, name, total, score) VALUES ('a', 'x', 10, 1.5)");
        jdbc.update("INSERT INTO t(id, name, total, score) VALUES ('b', 'y', 20, 2.5)");
        gateway = new JdbcSqlGateway(jdbc);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null) connection.close();
    }

    @Test
    void queryLowercasesColumnKeysAndReturnsAllRows() {
        var rows = gateway.query("SELECT ID, Name, total FROM t ORDER BY id");
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("id", "a").containsEntry("name", "x").containsEntry("total", 10);
        assertThat(rows.get(0)).doesNotContainKey("ID");
        assertThat(rows.get(1)).containsEntry("id", "b").containsEntry("total", 20);
        assertThat(gateway.query("SELECT * FROM t WHERE id=?", "missing")).isEmpty();
    }

    @Test
    void queryOneReturnsFirstRowOrNull() {
        assertThat(gateway.queryOne("SELECT * FROM t WHERE id=?", "b"))
                .containsEntry("id", "b").containsEntry("name", "y");
        assertThat(gateway.queryOne("SELECT * FROM t WHERE id=?", "missing")).isNull();
        assertThat(gateway.queryOne("SELECT * FROM t ORDER BY id")).isNotNull();
    }

    @Test
    void updateReturnsAffectedRowsAndCountReadsScalar() {
        assertThat(gateway.count("SELECT COUNT(*) FROM t")).isEqualTo(2L);
        assertThat(gateway.count("SELECT COUNT(*) FROM t WHERE id=?", "missing")).isZero();
        assertThat(gateway.update("UPDATE t SET name=? WHERE id=?", "z", "a")).isEqualTo(1);
        assertThat(gateway.update("UPDATE t SET name=? WHERE id=?", "z", "missing")).isZero();
        assertThat(gateway.count("SELECT COUNT(*) FROM t WHERE name=?", "z")).isEqualTo(1L);
        assertThat(gateway.queryOne("SELECT * FROM t WHERE id=?", "a")).containsEntry("name", "z");
    }

    @Test
    void strDefaultMethodReturnsFirstColumnOrNull() {
        assertThat(gateway.str("SELECT name FROM t WHERE id=?", "a")).isEqualTo("x");
        assertThat(gateway.str("SELECT name FROM t WHERE id=?", "missing")).isNull();
    }
}
