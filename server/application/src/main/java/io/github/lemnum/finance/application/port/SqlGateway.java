package io.github.lemnum.finance.application.port;

import java.util.List;
import java.util.Map;

/** 数据访问端口（SQL 由应用层编排，JDBC 实现在 infrastructure）。 */
public interface SqlGateway {
    List<Map<String, Object>> query(String sql, Object... args);

    Map<String, Object> queryOne(String sql, Object... args);

    int update(String sql, Object... args);

    long count(String sql, Object... args);

    default String str(String sql, Object... args) {
        Map<String, Object> row = queryOne(sql, args);
        if (row == null || row.isEmpty()) return null;
        Object v = row.values().iterator().next();
        return v == null ? null : String.valueOf(v);
    }
}
