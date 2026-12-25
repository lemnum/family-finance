package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.domain.ApiException;
import io.github.lemnum.finance.application.usecase.ImportService;
import java.io.IOException;
import java.util.Map;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/** 账单导入（微信 / 支付宝个人账单，见 docs/api/import.md）。 */
@RestController
@RequestMapping("/api/ledgers/{ledgerId}")
public class ImportController {
    private final ImportService imports;

    public ImportController(ImportService imports) {
        this.imports = imports;
    }

    /** 上传账单文件并解析出预览草稿（不落库）。multipart/form-data：file + source + password。 */
    @PostMapping(value = "/imports/preview", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ApiResponse<Object> preview(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @RequestParam(value = "source", required = false) String source,
                                       @RequestParam(value = "password", required = false) String password,
                                       @RequestPart(value = "file", required = false) MultipartFile file)
            throws IOException {
        if (file == null || file.isEmpty()) throw ApiException.of(1001, "请选择要导入的账单文件");
        return ApiResponse.ok(imports.preview(uid, ledgerId, source, file.getOriginalFilename(),
                file.getBytes(), password));
    }

    /** 确认入账（整批一个事务）。 */
    @PostMapping("/imports")
    public ApiResponse<Object> commit(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(imports.commit(uid, ledgerId, body));
    }

    /** 映射记忆规则列表。 */
    @GetMapping("/import-rules")
    public ApiResponse<Object> rules(@RequestAttribute("uid") String uid, @PathVariable String ledgerId) {
        return ApiResponse.ok(imports.listRules(uid, ledgerId));
    }

    /** 新增 / 覆盖一条映射记忆规则。 */
    @PostMapping("/import-rules")
    public ApiResponse<Object> saveRule(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                        @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(imports.saveRule(uid, ledgerId, body));
    }

    /** 删除一条映射记忆规则。 */
    @DeleteMapping("/import-rules/{ruleId}")
    public ApiResponse<Object> deleteRule(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @PathVariable String ruleId) {
        imports.deleteRule(uid, ledgerId, ruleId);
        return ApiResponse.ok(null);
    }
}
