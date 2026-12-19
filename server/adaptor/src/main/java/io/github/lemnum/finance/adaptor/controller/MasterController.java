package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.usecase.MasterService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class MasterController {
    private final MasterService master;

    public MasterController(MasterService master) {
        this.master = master;
    }

    // ---------- 类别模板 ----------

    @GetMapping("/category-templates")
    public ApiResponse<Object> templates(@RequestAttribute("uid") String uid) {
        return ApiResponse.ok(master.listTemplates(uid));
    }

    @GetMapping("/category-templates/{templateKey}")
    public ApiResponse<Object> template(@RequestAttribute("uid") String uid, @PathVariable String templateKey) {
        return ApiResponse.ok(master.getTemplate(uid, templateKey));
    }

    // ---------- 类别 ----------

    @GetMapping("/ledgers/{ledgerId}/categories")
    public ApiResponse<Object> categories(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @RequestParam(required = false) String includeDisabled) {
        return ApiResponse.ok(master.listCategories(uid, ledgerId, "true".equalsIgnoreCase(includeDisabled)));
    }

    @PostMapping("/ledgers/{ledgerId}/categories")
    public ApiResponse<Object> createCategory(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                              @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.createCategory(uid, ledgerId, body));
    }

    @PatchMapping("/ledgers/{ledgerId}/categories/{categoryId}")
    public ApiResponse<Object> patchCategory(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                             @PathVariable String categoryId,
                                             @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.patchCategory(uid, ledgerId, categoryId, body));
    }

    @PostMapping("/ledgers/{ledgerId}/categories/apply-template")
    public ApiResponse<Object> applyTemplate(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                             @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.applyTemplate(uid, ledgerId, body));
    }

    // ---------- 标签 ----------

    @GetMapping("/ledgers/{ledgerId}/tags")
    public ApiResponse<Object> tags(@RequestAttribute("uid") String uid, @PathVariable String ledgerId) {
        return ApiResponse.ok(master.listTags(uid, ledgerId));
    }

    @PostMapping("/ledgers/{ledgerId}/tags")
    public ApiResponse<Object> createTag(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                         @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.createTag(uid, ledgerId, body));
    }

    @PatchMapping("/ledgers/{ledgerId}/tags/{tagId}")
    public ApiResponse<Object> patchTag(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                        @PathVariable String tagId,
                                        @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.patchTag(uid, ledgerId, tagId, body));
    }

    @DeleteMapping("/ledgers/{ledgerId}/tags/{tagId}")
    public ApiResponse<Object> deleteTag(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                         @PathVariable String tagId) {
        master.deleteTag(uid, ledgerId, tagId);
        return ApiResponse.<Object>ok(null);
    }

    // ---------- 账户 ----------

    @GetMapping("/ledgers/{ledgerId}/accounts")
    public ApiResponse<Object> accounts(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                        @RequestParam(required = false) String status) {
        return ApiResponse.ok(master.listAccounts(uid, ledgerId, status));
    }

    @PostMapping("/ledgers/{ledgerId}/accounts")
    public ApiResponse<Object> createAccount(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                             @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.createAccount(uid, ledgerId, body));
    }

    @GetMapping("/ledgers/{ledgerId}/accounts/{accountId}")
    public ApiResponse<Object> getAccount(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @PathVariable String accountId) {
        return ApiResponse.ok(master.getAccount(uid, ledgerId, accountId));
    }

    @PatchMapping("/ledgers/{ledgerId}/accounts/{accountId}")
    public ApiResponse<Object> patchAccount(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String accountId,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.patchAccount(uid, ledgerId, accountId, body));
    }

    @DeleteMapping("/ledgers/{ledgerId}/accounts/{accountId}")
    public ApiResponse<Object> deleteAccount(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                             @PathVariable String accountId) {
        master.deleteAccount(uid, ledgerId, accountId);
        return ApiResponse.<Object>ok(null);
    }

    @PostMapping("/ledgers/{ledgerId}/accounts/{accountId}/opening")
    public ApiResponse<Object> opening(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @PathVariable String accountId,
                                       @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.accountOpening(uid, ledgerId, accountId, body));
    }

    // ---------- 资产 ----------

    @GetMapping("/ledgers/{ledgerId}/assets")
    public ApiResponse<Object> assets(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @RequestParam(required = false) String assetType,
                                      @RequestParam(required = false) String status,
                                      @RequestParam(required = false) String includeDeleted) {
        return ApiResponse.ok(master.listAssets(uid, ledgerId, assetType, status, "true".equalsIgnoreCase(includeDeleted)));
    }

    @PostMapping("/ledgers/{ledgerId}/assets")
    public ApiResponse<Object> createAsset(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                           @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.createAsset(uid, ledgerId, body));
    }

    @GetMapping("/ledgers/{ledgerId}/assets/{assetId}")
    public ApiResponse<Object> getAsset(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                        @PathVariable String assetId) {
        return ApiResponse.ok(master.getAsset(uid, ledgerId, assetId));
    }

    @PatchMapping("/ledgers/{ledgerId}/assets/{assetId}")
    public ApiResponse<Object> patchAsset(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @PathVariable String assetId,
                                          @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.patchAsset(uid, ledgerId, assetId, body));
    }

    @PostMapping("/ledgers/{ledgerId}/assets/{assetId}/extract")
    public ApiResponse<Object> extract(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @PathVariable String assetId,
                                       @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.extractAsset(uid, ledgerId, assetId, body));
    }

    // ---------- 负债 ----------

    @GetMapping("/ledgers/{ledgerId}/liabilities")
    public ApiResponse<Object> liabilities(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                           @RequestParam(required = false) String status) {
        return ApiResponse.ok(master.listLiabilities(uid, ledgerId, status));
    }

    @PostMapping("/ledgers/{ledgerId}/liabilities")
    public ApiResponse<Object> createLiability(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                               @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.createLiability(uid, ledgerId, body));
    }

    @GetMapping("/ledgers/{ledgerId}/liabilities/{liabilityId}")
    public ApiResponse<Object> getLiability(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String liabilityId) {
        return ApiResponse.ok(master.getLiability(uid, ledgerId, liabilityId));
    }

    @PatchMapping("/ledgers/{ledgerId}/liabilities/{liabilityId}")
    public ApiResponse<Object> patchLiability(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                              @PathVariable String liabilityId,
                                              @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(master.patchLiability(uid, ledgerId, liabilityId, body));
    }
}
