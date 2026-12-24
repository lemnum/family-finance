package io.github.lemnum.finance.infrastructure.persistence;

import io.github.lemnum.finance.application.port.LookupRepository;
import io.github.lemnum.finance.application.port.SqlGateway;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Repository;

/** LookupRepository 的 JDBC 实现：SQL 收敛在 infrastructure 层。 */
@Repository
public class JdbcLookupRepository implements LookupRepository {
    private final SqlGateway db;

    public JdbcLookupRepository(SqlGateway db) {
        this.db = db;
    }

    @Override
    public Map<String, Object> findAccount(String ledgerId, String accountId) {
        return db.queryOne("SELECT * FROM account WHERE id=? AND ledger_id=? AND deleted_seq=0", accountId, ledgerId);
    }

    @Override
    public Map<String, Object> findCategory(String ledgerId, String categoryId) {
        return db.queryOne("SELECT * FROM category WHERE id=? AND ledger_id=? AND deleted_seq=0", categoryId, ledgerId);
    }

    @Override
    public Map<String, Object> findCategoryNameAndParent(String ledgerId, String categoryId) {
        return db.queryOne("SELECT name, parent_id FROM category WHERE id=? AND ledger_id=?", categoryId, ledgerId);
    }

    @Override
    public Map<String, Object> findCategoryParent(String ledgerId, String categoryId) {
        return db.queryOne("SELECT parent_id FROM category WHERE id=? AND ledger_id=?", categoryId, ledgerId);
    }

    @Override
    public List<String> childCategoryIds(String ledgerId, String parentId) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> r : db.query(
                "SELECT id FROM category WHERE ledger_id=? AND parent_id=?", ledgerId, parentId)) {
            Object id = r.get("id");
            if (id != null) out.add(String.valueOf(id));
        }
        return out;
    }

    @Override
    public Map<String, Object> findActiveMemberUser(String ledgerId, String userId) {
        return db.queryOne(
                "SELECT u.* FROM ledger_member m JOIN sys_user u ON u.id=m.user_id "
                        + "WHERE m.ledger_id=? AND m.user_id=? AND m.status='active' AND m.deleted_seq=0 AND u.deleted_seq=0",
                ledgerId, userId);
    }

    @Override
    public Map<String, Object> findUserDisplayName(String userId) {
        return db.queryOne("SELECT username, nickname FROM sys_user WHERE id=?", userId);
    }

    @Override
    public Map<String, Object> findTag(String ledgerId, String tagId) {
        return db.queryOne("SELECT * FROM tag WHERE id=? AND ledger_id=? AND deleted_seq=0", tagId, ledgerId);
    }

    @Override
    public Map<String, Object> findAsset(String ledgerId, String assetId) {
        return db.queryOne("SELECT * FROM asset WHERE id=? AND ledger_id=? AND deleted_seq=0", assetId, ledgerId);
    }

    @Override
    public Map<String, Object> findLiability(String ledgerId, String liabilityId) {
        return db.queryOne("SELECT * FROM liability WHERE id=? AND ledger_id=? AND deleted_seq=0", liabilityId, ledgerId);
    }
}
