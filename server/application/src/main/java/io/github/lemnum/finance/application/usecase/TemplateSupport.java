package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Core;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

/** 类别模板：平台只读树 + 建账/手动套用复制。 */
@Service
public class TemplateSupport {
    private final SqlGateway db;

    public TemplateSupport(SqlGateway db) {
        this.db = db;
    }

    public List<Map<String, Object>> listTemplates() {
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : db.query(
                "SELECT template_key, template_name, COUNT(*) cnt FROM category_template GROUP BY template_key, template_name ORDER BY template_key")) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("templateKey", Rows.str(r, "template_key"));
            m.put("templateName", Rows.str(r, "template_name"));
            m.put("categoryCount", Rows.lng(r, "cnt", 0));
            out.add(m);
        }
        return out;
    }

    public Map<String, Object> getTemplate(String templateKey) {
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM category_template WHERE template_key=? ORDER BY direction, sort_order, name", templateKey);
        if (rows.isEmpty()) throw ApiException.of(4011, "类别模板不存在");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("templateKey", templateKey);
        out.put("templateName", Rows.str(rows.get(0), "template_name"));
        out.put("income", buildTree(rows, "income", null));
        out.put("expense", buildTree(rows, "expense", null));
        return out;
    }

    private List<Map<String, Object>> buildTree(List<Map<String, Object>> rows, String direction, String parentId) {
        List<Map<String, Object>> out = new ArrayList<>();
        List<Map<String, Object>> children = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            if (!direction.equals(Rows.str(r, "direction"))) continue;
            String pid = Rows.str(r, "parent_id");
            if (parentId == null ? pid != null : !parentId.equals(pid)) continue;
            children.add(r);
        }
        children.sort(Comparator.comparingInt((Map<String, Object> r) -> Rows.integer(r, "sort_order", 0))
                .thenComparing(r -> Rows.str(r, "name")));
        for (Map<String, Object> r : children) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("id", Rows.str(r, "id"));
            n.put("direction", Rows.str(r, "direction"));
            n.put("parentId", Rows.str(r, "parent_id"));
            n.put("name", Rows.str(r, "name"));
            n.put("color", Rows.str(r, "color"));
            n.put("sortOrder", Rows.lng(r, "sort_order"));
            n.put("status", "active");
            n.put("children", buildTree(rows, direction, Rows.str(r, "id")));
            out.add(n);
        }
        return out;
    }

    /** 按方向+父路径+名称查重复制；返回 [created, skipped]。 */
    public int[] copyTemplate(String ledgerId, String templateKey) {
        List<Map<String, Object>> rows = db.query(
                "SELECT * FROM category_template WHERE template_key=? ORDER BY sort_order, name", templateKey);
        if (rows.isEmpty()) throw ApiException.of(4011, "类别模板不存在");
        int[] counts = new int[2];
        for (String direction : List.of("income", "expense")) {
            copyChildren(ledgerId, rows, direction, null, null, counts);
        }
        return counts;
    }

    private void copyChildren(String ledgerId, List<Map<String, Object>> tmplRows, String direction,
                              String tmplParentId, String newParentId, int[] counts) {
        List<Map<String, Object>> children = new ArrayList<>();
        for (Map<String, Object> r : tmplRows) {
            if (!direction.equals(Rows.str(r, "direction"))) continue;
            String pid = Rows.str(r, "parent_id");
            if (tmplParentId == null ? pid != null : !tmplParentId.equals(pid)) continue;
            children.add(r);
        }
        children.sort(Comparator.comparingInt((Map<String, Object> r) -> Rows.integer(r, "sort_order", 0))
                .thenComparing(r -> Rows.str(r, "name")));
        for (Map<String, Object> r : children) {
            String name = Rows.str(r, "name");
            Map<String, Object> existing = db.queryOne(
                    "SELECT id FROM category WHERE ledger_id=? AND direction=? AND IFNULL(parent_id,'')=? AND name=? AND deleted_seq=0",
                    ledgerId, direction, newParentId == null ? "" : newParentId, name);
            String newId;
            if (existing != null) {
                newId = Rows.str(existing, "id");
                counts[1]++;
            } else {
                newId = Core.ulid();
                long now = Core.now();
                db.update("INSERT INTO category(id, ledger_id, direction, parent_id, name, color, sort_order, status, created_at, updated_at) "
                                + "VALUES (?,?,?,?,?,?,?,'active',?,?)",
                        newId, ledgerId, direction, newParentId, name, Rows.str(r, "color"),
                        Rows.integer(r, "sort_order", 0), now, now);
                counts[0]++;
            }
            copyChildren(ledgerId, tmplRows, direction, Rows.str(r, "id"), newId, counts);
        }
    }
}
