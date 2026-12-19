package io.github.lemnum.finance.application.usecase;

import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.domain.Rows;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;

/** 账本内主数据查找、类别路径/子树与快照辅助。 */
@Service
public class LookupSupport {
    private final SqlGateway db;

    public LookupSupport(SqlGateway db) {
        this.db = db;
    }

    public Map<String, Object> activeAccount(String ledgerId, String accountId) {
        if (accountId == null) return null;
        Map<String, Object> a = db.queryOne("SELECT * FROM account WHERE id=? AND ledger_id=? AND deleted_seq=0", accountId, ledgerId);
        if (a == null || !"active".equals(Rows.str(a, "status"))) {
            throw ApiException.of(1006, "账户不存在或已停用");
        }
        return a;
    }

    public Map<String, Object> anyAccount(String ledgerId, String accountId) {
        if (accountId == null) return null;
        Map<String, Object> a = db.queryOne("SELECT * FROM account WHERE id=? AND ledger_id=? AND deleted_seq=0", accountId, ledgerId);
        if (a == null) throw ApiException.of(1006, "账户不存在");
        return a;
    }

    public Map<String, Object> category(String ledgerId, String categoryId, boolean requireActive) {
        Map<String, Object> c = db.queryOne("SELECT * FROM category WHERE id=? AND ledger_id=? AND deleted_seq=0", categoryId, ledgerId);
        if (c == null || (requireActive && !"active".equals(Rows.str(c, "status")))) {
            throw ApiException.of(1006, "类别不存在或已停用");
        }
        return c;
    }

    public String categoryPath(String ledgerId, String categoryId) {
        if (categoryId == null) return null;
        List<String> names = new ArrayList<>();
        String cur = categoryId;
        int guard = 0;
        while (cur != null && guard++ < 10) {
            Map<String, Object> c = db.queryOne("SELECT name, parent_id FROM category WHERE id=? AND ledger_id=?", cur, ledgerId);
            if (c == null) break;
            names.add(0, Rows.str(c, "name"));
            cur = Rows.str(c, "parent_id");
        }
        return String.join("/", names);
    }

    public int categoryLevel(String ledgerId, String categoryId) {
        int level = 1;
        String cur = categoryId;
        int guard = 0;
        while (cur != null && guard++ < 10) {
            Map<String, Object> c = db.queryOne("SELECT parent_id FROM category WHERE id=? AND ledger_id=?", cur, ledgerId);
            if (c == null) break;
            cur = Rows.str(c, "parent_id");
            if (cur != null) level++;
        }
        return level;
    }

    public Set<String> categorySubtree(String ledgerId, String rootId) {
        Set<String> out = new LinkedHashSet<>();
        if (rootId == null) return out;
        Deque<String> queue = new ArrayDeque<>();
        queue.add(rootId);
        while (!queue.isEmpty()) {
            String cur = queue.poll();
            if (!out.add(cur)) continue;
            for (Map<String, Object> c : db.query("SELECT id FROM category WHERE ledger_id=? AND parent_id=?", ledgerId, cur)) {
                queue.add(Rows.str(c, "id"));
            }
        }
        return out;
    }

    public Map<String, Object> memberUser(String ledgerId, String userId) {
        if (userId == null) return null;
        Map<String, Object> row = db.queryOne(
                "SELECT u.* FROM ledger_member m JOIN sys_user u ON u.id=m.user_id "
                        + "WHERE m.ledger_id=? AND m.user_id=? AND m.status='active' AND m.deleted_seq=0 AND u.deleted_seq=0",
                ledgerId, userId);
        if (row == null) throw ApiException.of(1006, "归属人不是当前账本的有效成员");
        return row;
    }

    public String userName(String userId) {
        if (userId == null) return null;
        Map<String, Object> u = db.queryOne("SELECT username, nickname FROM sys_user WHERE id=?", userId);
        if (u == null) return null;
        String nick = Rows.str(u, "nickname");
        return nick == null || nick.isBlank() ? Rows.str(u, "username") : nick;
    }

    public Map<String, Object> activeTag(String ledgerId, String tagId) {
        Map<String, Object> t = db.queryOne("SELECT * FROM tag WHERE id=? AND ledger_id=? AND deleted_seq=0", tagId, ledgerId);
        if (t == null) throw ApiException.of(1006, "标签不存在");
        return t;
    }

    public void validateTags(String ledgerId, List<String> tagIds) {
        if (tagIds == null) return;
        if (tagIds.size() > 10) throw ApiException.of(1004, "标签最多 10 个");
        for (String id : tagIds) activeTag(ledgerId, id);
    }

    public Map<String, Object> activeAsset(String ledgerId, String assetId) {
        Map<String, Object> a = db.queryOne("SELECT * FROM asset WHERE id=? AND ledger_id=? AND deleted_seq=0", assetId, ledgerId);
        if (a == null) throw ApiException.of(1006, "资产不存在");
        return a;
    }

    public Map<String, Object> activeLiability(String ledgerId, String liabilityId) {
        Map<String, Object> l = db.queryOne("SELECT * FROM liability WHERE id=? AND ledger_id=? AND deleted_seq=0", liabilityId, ledgerId);
        if (l == null || !"active".equals(Rows.str(l, "status"))) throw ApiException.of(1006, "负债不存在或已结清");
        return l;
    }
}
