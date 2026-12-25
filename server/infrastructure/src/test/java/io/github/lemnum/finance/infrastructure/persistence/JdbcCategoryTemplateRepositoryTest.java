package io.github.lemnum.finance.infrastructure.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

class JdbcCategoryTemplateRepositoryTest {

    private Connection connection;
    private JdbcTemplate jdbc;
    private JdbcCategoryTemplateRepository repo;

    @BeforeEach
    void setUp() throws Exception {
        connection = DriverManager.getConnection("jdbc:sqlite::memory:");
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        jdbc.execute("CREATE TABLE category_template (template_key TEXT, template_name TEXT, direction TEXT, "
                + "parent_id TEXT, name TEXT, color TEXT, sort_order INTEGER)");
        jdbc.execute("CREATE TABLE category (id TEXT, ledger_id TEXT, direction TEXT, parent_id TEXT, name TEXT, "
                + "color TEXT, sort_order INTEGER, status TEXT, created_at INTEGER, updated_at INTEGER, "
                + "deleted_seq INTEGER DEFAULT 0)");

        jdbc.update("INSERT INTO category_template VALUES ('tpl_a','家庭常用','expense',NULL,'餐饮','#f00',2)");
        jdbc.update("INSERT INTO category_template VALUES ('tpl_a','家庭常用','expense','p1','午餐','#0f0',1)");
        jdbc.update("INSERT INTO category_template VALUES ('tpl_a','家庭常用','income',NULL,'工资','#00f',1)");
        jdbc.update("INSERT INTO category_template VALUES ('tpl_b','极简','expense',NULL,'交通','#111',1)");

        repo = new JdbcCategoryTemplateRepository(new JdbcSqlGateway(jdbc));
    }

    @AfterEach
    void tearDown() throws Exception {
        if (connection != null) connection.close();
    }

    @Test
    void listsTemplateSummariesGroupedAndOrdered() {
        List<Map<String, Object>> rows = repo.listTemplateSummaries();
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0)).containsEntry("template_key", "tpl_a").containsEntry("template_name", "家庭常用");
        assertThat(((Number) rows.get(0).get("cnt")).intValue()).isEqualTo(3);
        assertThat(rows.get(1)).containsEntry("template_key", "tpl_b");
        assertThat(((Number) rows.get(1).get("cnt")).intValue()).isEqualTo(1);
    }

    @Test
    void listsTemplateRowsOrderedByDirectionSortOrderName() {
        List<Map<String, Object>> rows = repo.listTemplateRows("tpl_a");
        assertThat(rows).extracting(r -> r.get("name")).containsExactly("午餐", "餐饮", "工资");
        assertThat(repo.listTemplateRows("missing")).isEmpty();
    }

    @Test
    void findsCategoryIdByDirectionParentAndNameIgnoringDeleted() {
        jdbc.update("INSERT INTO category VALUES ('c1','l1','expense',NULL,'餐饮','#f00',2,'active',1,1,0)");
        jdbc.update("INSERT INTO category VALUES ('c2','l1','expense','c1','午餐','#0f0',1,'active',1,1,0)");
        jdbc.update("INSERT INTO category VALUES ('c3','l1','expense',NULL,'删除的','#000',0,'active',1,1,5)");
        jdbc.update("INSERT INTO category VALUES ('c4','l2','expense',NULL,'餐饮','#f00',2,'active',1,1,0)");

        assertThat(repo.findCategoryIdByName("l1", "expense", "", "餐饮")).containsEntry("id", "c1");
        assertThat(repo.findCategoryIdByName("l1", "expense", "c1", "午餐")).containsEntry("id", "c2");
        // 根级调用方须传空串（SQL 为 IFNULL(parent_id,'')=?，传 null 不匹配）
        assertThat(repo.findCategoryIdByName("l1", "expense", null, "餐饮")).isNull();
        assertThat(repo.findCategoryIdByName("l1", "expense", "", "删除的")).isNull();
        assertThat(repo.findCategoryIdByName("l1", "income", "", "餐饮")).isNull();
        assertThat(repo.findCategoryIdByName("l1", "expense", "c1", "餐饮")).isNull();
        // 跨账本同名不串账本
        assertThat(repo.findCategoryIdByName("l2", "expense", "", "餐饮")).containsEntry("id", "c4");
    }

    @Test
    void insertCategoryWritesActiveRow() {
        repo.insertCategory("c9", "l1", "income", null, "奖金", "#abc", 5, 1700000000000L);
        Map<String, Object> row = new JdbcSqlGateway(jdbc).queryOne("SELECT * FROM category WHERE id=?", "c9");
        assertThat(row).containsEntry("ledger_id", "l1").containsEntry("direction", "income")
                .containsEntry("name", "奖金").containsEntry("status", "active")
                .containsEntry("sort_order", 5);
        assertThat(((Number) row.get("created_at")).longValue()).isEqualTo(1700000000000L);
        assertThat(((Number) row.get("updated_at")).longValue()).isEqualTo(1700000000000L);
    }
}
