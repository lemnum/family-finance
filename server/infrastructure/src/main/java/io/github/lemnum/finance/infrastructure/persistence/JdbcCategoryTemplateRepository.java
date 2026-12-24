package io.github.lemnum.finance.infrastructure.persistence;

import io.github.lemnum.finance.application.port.CategoryTemplateRepository;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/** CategoryTemplateRepository 的 JDBC 实现。 */
@Repository
public class JdbcCategoryTemplateRepository implements CategoryTemplateRepository {
    private final SqlGateway db;

    public JdbcCategoryTemplateRepository(SqlGateway db) {
        this.db = db;
    }

    @Override
    public List<Map<String, Object>> listTemplateSummaries() {
        return db.query(
                "SELECT template_key, template_name, COUNT(*) cnt FROM category_template "
                        + "GROUP BY template_key, template_name ORDER BY template_key");
    }

    @Override
    public List<Map<String, Object>> listTemplateRows(String templateKey) {
        return db.query(
                "SELECT * FROM category_template WHERE template_key=? ORDER BY direction, sort_order, name", templateKey);
    }

    @Override
    public Map<String, Object> findCategoryIdByName(String ledgerId, String direction, String parentIdOrEmpty, String name) {
        return db.queryOne(
                "SELECT id FROM category WHERE ledger_id=? AND direction=? AND IFNULL(parent_id,'')=? AND name=? AND deleted_seq=0",
                ledgerId, direction, parentIdOrEmpty, name);
    }

    @Override
    public void insertCategory(String id, String ledgerId, String direction, String parentId, String name, String color,
                               int sortOrder, long now) {
        db.update("INSERT INTO category(id, ledger_id, direction, parent_id, name, color, sort_order, status, created_at, updated_at) "
                        + "VALUES (?,?,?,?,?,?,?,'active',?,?)",
                id, ledgerId, direction, parentId, name, color, sortOrder, now, now);
    }
}
