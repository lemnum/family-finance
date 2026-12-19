package io.github.lemnum.finance.infrastructure.persistence;

import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SqlGateway 的 JDBC 实现（SQLite 单写者，列名统一小写）。 */
@Repository
public class JdbcSqlGateway implements SqlGateway {
    private final JdbcTemplate jdbc;

    public JdbcSqlGateway(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private static Map<String, Object> lowerKeys(Map<String, Object> row) {
        Map<String, Object> out = new LinkedHashMap<>();
        if (row != null) {
            for (Map.Entry<String, Object> e : row.entrySet()) {
                out.put(e.getKey().toLowerCase(), e.getValue());
            }
        }
        return out;
    }

    @Override
    public List<Map<String, Object>> query(String sql, Object... args) {
        List<Map<String, Object>> raw = jdbc.queryForList(sql, args);
        List<Map<String, Object>> out = new ArrayList<>(raw.size());
        for (Map<String, Object> r : raw) out.add(lowerKeys(r));
        return out;
    }

    @Override
    public Map<String, Object> queryOne(String sql, Object... args) {
        List<Map<String, Object>> raw = jdbc.queryForList(sql, args);
        if (raw.isEmpty()) return null;
        return lowerKeys(raw.get(0));
    }

    @Override
    public int update(String sql, Object... args) {
        return jdbc.update(sql, args);
    }

    @Override
    public long count(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0L : v;
    }
}
