package io.github.lemnum.finance.application.port;

import java.util.List;
import java.util.Map;

/** 类别模板（平台只读树 + 建账/手动套用时的复制落库）仓储端口。 */
public interface CategoryTemplateRepository {

    /** 模板摘要：template_key / template_name / 类别数。 */
    List<Map<String, Object>> listTemplateSummaries();

    /** 指定模板的全部类别模板行（按 direction, sort_order, name）。 */
    List<Map<String, Object>> listTemplateRows(String templateKey);

    /** 按账本内 方向 + 父级 + 名称 查未删除的类别 id。 */
    Map<String, Object> findCategoryIdByName(String ledgerId, String direction, String parentIdOrEmpty, String name);

    void insertCategory(String id, String ledgerId, String direction, String parentId, String name, String color,
                        int sortOrder, long now);
}
