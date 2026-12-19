package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.usecase.RecordService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ledgers/{ledgerId}/records")
public class RecordController {
    private final RecordService records;

    public RecordController(RecordService records) {
        this.records = records;
    }

    @PostMapping
    public ApiResponse<Object> create(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(records.create(uid, ledgerId, body));
    }

    @GetMapping
    public ApiResponse<Object> list(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                     @RequestParam Map<String, String> params) {
        return ApiResponse.ok(records.list(uid, ledgerId, params));
    }

    @GetMapping("/{logicalRecordId}")
    public ApiResponse<Object> detail(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @PathVariable String logicalRecordId) {
        return ApiResponse.ok(records.detail(uid, ledgerId, logicalRecordId));
    }

    @PutMapping("/{logicalRecordId}")
    public ApiResponse<Object> modify(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @PathVariable String logicalRecordId,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(records.modify(uid, ledgerId, logicalRecordId, body));
    }

    @DeleteMapping("/{logicalRecordId}")
    public ApiResponse<Object> delete(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @PathVariable String logicalRecordId) {
        return ApiResponse.ok(records.delete(uid, ledgerId, logicalRecordId));
    }
}
