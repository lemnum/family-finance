package io.github.lemnum.finance.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class JdbcLookupRepositoryTest {

    private Connection connection;
    private JdbcLookupRepository repo;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        JdbcTemplate jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        jdbc.execute("CREATE TABLE account (id TEXT, ledger_id TEXT, name TEXT, deleted_seq INTEGER DEFAULT 0)");
        jdbc.execute("CREATE TABLE category (id TEXT, ledger_id TEXT, direction TEXT, parent_id TEXT, name TEXT, deleted_seq INTEGER DEFAULT 0)");
        jdbc.execute("CREATE TABLE sys_user (id TEXT, username TEXT, nickname TEXT, deleted_seq INTEGER DEFAULT 0)");
        jdbc.execute("CREATE TABLE ledger_member (id TEXT, ledger_id TEXT, user_id TEXT, status TEXT, deleted_seq INTEGER DEFAULT 0)");
        jdbc.execute("CREATE TABLE tag (id TEXT, ledger_id TEXT, name TEXT, deleted_seq INTEGER DEFAULT 0)");
        jdbc.execute("CREATE TABLE asset (id TEXT, ledger_id TEXT, name TEXT, deleted_seq INTEGER DEFAULT 0)");
        jdbc.execute("CREATE TABLE liability (id TEXT, ledger_id TEXT, name TEXT, deleted_seq INTEGER DEFAULT 0)");

        jdbc.update("INSERT INTO account VALUES ('a1','l1','储蓄卡',0)");
        jdbc.update("INSERT INTO account VALUES ('a2','l1','已删卡',1)");
        jdbc.update("INSERT INTO account VALUES ('a3','l2','别人的卡',0)");

        jdbc.update("INSERT INTO category VALUES ('c1','l1','expense',NULL,'餐饮',0)");
        jdbc.update("INSERT INTO category VALUES ('c2','l1','expense','c1','午餐',0)");
        jdbc.update("INSERT INTO category VALUES ('c3','l1','expense','c1','晚餐',1)");
        jdbc.update("INSERT INTO category VALUES ('c4','l1','income',NULL,'工资',0)");

        jdbc.update("INSERT INTO sys_user VALUES ('u1','alice','小艾',0)");
        jdbc.update("INSERT INTO sys_user VALUES ('u2','bob','小博',0)");

        jdbc.update("INSERT INTO ledger_member VALUES ('m1','l1','u1','active',0)");
        jdbc.update("INSERT INTO ledger_member VALUES ('m2','l1','u2','removed',0)");

        jdbc.update("INSERT INTO tag VALUES ('t1','l1','加班',0)");
        jdbc.update("INSERT INTO tag VALUES ('t2','l1','已删标签',1)");
        jdbc.update("INSERT INTO tag VALUES ('t3','l2','别的标签',0)");

        jdbc.update("INSERT INTO asset VALUES ('as1','l1','理财',0)");
        jdbc.update("INSERT INTO asset VALUES ('as2','l1','已删资产',1)");

        jdbc.update("INSERT INTO liability VALUES ('li1','l1','房贷',0)");
        jdbc.update("INSERT INTO liability VALUES ('li2','l2','别人的负债',0)");

        repo = new JdbcLookupRepository(new JdbcSqlGateway(jdbc));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null) connection.close();
    }

    @Test
    void findsAccountAndCategoryWithinLedgerAndNotDeleted() {
        assertThat(repo.findAccount("l1", "a1")).containsEntry("name", "储蓄卡");
        assertThat(repo.findAccount("l1", "a2")).isNull();
        assertThat(repo.findAccount("l1", "a3")).isNull();
        assertThat(repo.findAccount("l1", "missing")).isNull();

        assertThat(repo.findCategory("l1", "c1")).containsEntry("name", "餐饮");
        assertThat(repo.findCategory("l1", "missing")).isNull();
    }

    @Test
    void readsCategoryHierarchyByNameAndChildren() {
        Map<String, Object> nameAndParent = repo.findCategoryNameAndParent("l1", "c2");
        assertThat(nameAndParent).containsEntry("name", "午餐").containsEntry("parent_id", "c1");
        // 该查询不筛 deleted_seq，与既有口径一致
        assertThat(repo.findCategoryNameAndParent("l1", "c3")).containsEntry("name", "晚餐");
        assertThat(repo.findCategoryParent("l1", "c2")).containsEntry("parent_id", "c1");
        assertThat(repo.findCategoryParent("l1", "missing")).isNull();

        assertThat(repo.childCategoryIds("l1", "c1")).containsExactlyInAnyOrder("c2", "c3");
        assertThat(repo.childCategoryIds("l1", "missing")).isEmpty();
    }

    @Test
    void findsActiveMemberUserAndDisplayName() {
        Map<String, Object> active = repo.findActiveMemberUser("l1", "u1");
        assertThat(active).containsEntry("username", "alice").containsEntry("nickname", "小艾");
        assertThat(repo.findActiveMemberUser("l1", "u2")).isNull(); // removed
        assertThat(repo.findActiveMemberUser("l1", "missing")).isNull();

        assertThat(repo.findUserDisplayName("u1"))
                .containsEntry("username", "alice").containsEntry("nickname", "小艾");
        assertThat(repo.findUserDisplayName("missing")).isNull();
    }

    @Test
    void findsTagAssetAndLiabilityWithinLedgerNotDeleted() {
        assertThat(repo.findTag("l1", "t1")).containsEntry("name", "加班");
        assertThat(repo.findTag("l1", "t2")).isNull();
        assertThat(repo.findTag("l1", "t3")).isNull();

        assertThat(repo.findAsset("l1", "as1")).containsEntry("name", "理财");
        assertThat(repo.findAsset("l1", "as2")).isNull();

        assertThat(repo.findLiability("l1", "li1")).containsEntry("name", "房贷");
        assertThat(repo.findLiability("l1", "li2")).isNull();
    }
}
