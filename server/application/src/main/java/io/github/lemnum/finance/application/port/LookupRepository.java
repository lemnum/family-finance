package io.github.lemnum.finance.application.port;

import java.util.List;
import java.util.Map;

/**
 * 账本内主数据只读查找端口（实现见 infrastructure）。
 * 只负责取行，不存在/停用等业务判断留在 {@code LookupSupport}。
 */
public interface LookupRepository {

    Map<String, Object> findAccount(String ledgerId, String accountId);

    Map<String, Object> findCategory(String ledgerId, String categoryId);

    /** 只取类别名称与父级（路径/层级计算用）。 */
    Map<String, Object> findCategoryNameAndParent(String ledgerId, String categoryId);

    /** 只取父级 id（层级计算用，不筛 deleted_seq，与既有口径一致）。 */
    Map<String, Object> findCategoryParent(String ledgerId, String categoryId);

    List<String> childCategoryIds(String ledgerId, String parentId);

    Map<String, Object> findActiveMemberUser(String ledgerId, String userId);

    Map<String, Object> findUserDisplayName(String userId);

    Map<String, Object> findTag(String ledgerId, String tagId);

    Map<String, Object> findAsset(String ledgerId, String assetId);

    Map<String, Object> findLiability(String ledgerId, String liabilityId);
}
