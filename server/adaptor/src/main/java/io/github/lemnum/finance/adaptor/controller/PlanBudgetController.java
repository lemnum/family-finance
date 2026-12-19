package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.usecase.PlanService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ledgers/{ledgerId}")
public class PlanBudgetController {
    private final PlanService plans;

    public PlanBudgetController(PlanService plans) {
        this.plans = plans;
    }

    @GetMapping("/plans")
    public ApiResponse<Object> listPlans(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                         @RequestParam(required = false) String status) {
        return ApiResponse.ok(plans.listPlans(uid, ledgerId, status));
    }

    @PostMapping("/plans")
    public ApiResponse<Object> createPlan(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(plans.createPlan(uid, ledgerId, body));
    }

    @GetMapping("/plans/{planId}")
    public ApiResponse<Object> getPlan(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @PathVariable String planId) {
        return ApiResponse.ok(plans.getPlan(uid, ledgerId, planId));
    }

    @PatchMapping("/plans/{planId}")
    public ApiResponse<Object> patchPlan(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                         @PathVariable String planId,
                                         @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(plans.patchPlan(uid, ledgerId, planId, body));
    }

    @PostMapping("/plans/{planId}/pause")
    public ApiResponse<Object> pause(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                     @PathVariable String planId) {
        return ApiResponse.ok(plans.pausePlan(uid, ledgerId, planId));
    }

    @PostMapping("/plans/{planId}/resume")
    public ApiResponse<Object> resume(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @PathVariable String planId) {
        return ApiResponse.ok(plans.resumePlan(uid, ledgerId, planId));
    }

    @PostMapping("/plans/{planId}/end")
    public ApiResponse<Object> end(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                   @PathVariable String planId) {
        return ApiResponse.ok(plans.endPlan(uid, ledgerId, planId));
    }

    @GetMapping("/plans/{planId}/presets")
    public ApiResponse<Object> listPresets(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                           @PathVariable String planId) {
        return ApiResponse.ok(plans.listPresets(uid, ledgerId, planId));
    }

    @PostMapping("/plans/{planId}/presets")
    public ApiResponse<Object> createPreset(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String planId,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(plans.createPreset(uid, ledgerId, planId, body));
    }

    @PutMapping("/plans/{planId}/presets/{presetId}")
    public ApiResponse<Object> updatePreset(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String planId, @PathVariable String presetId,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(plans.updatePreset(uid, ledgerId, planId, presetId, body));
    }

    @DeleteMapping("/plans/{planId}/presets/{presetId}")
    public ApiResponse<Object> deletePreset(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String planId, @PathVariable String presetId) {
        plans.deletePreset(uid, ledgerId, planId, presetId);
        return ApiResponse.<Object>ok(null);
    }

    @GetMapping("/pendings")
    public ApiResponse<Object> listPendings(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @RequestParam(required = false) String planId,
                                            @RequestParam(required = false) String status) {
        return ApiResponse.ok(plans.listPendings(uid, ledgerId, planId, status));
    }

    @PatchMapping("/pendings/{pendingId}")
    public ApiResponse<Object> patchPending(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String pendingId,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(plans.patchPending(uid, ledgerId, pendingId, body));
    }

    @PostMapping("/pendings/{pendingId}/confirm")
    public ApiResponse<Object> confirm(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @PathVariable String pendingId,
                                       @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(plans.confirmPending(uid, ledgerId, pendingId, body));
    }

    @PostMapping("/pendings/{pendingId}/skip")
    public ApiResponse<Object> skip(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                    @PathVariable String pendingId) {
        return ApiResponse.ok(plans.skipPending(uid, ledgerId, pendingId));
    }

    @GetMapping("/budgets")
    public ApiResponse<Object> getBudgets(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @RequestParam(required = false) String periodType,
                                          @RequestParam(required = false) String periodKey) {
        return ApiResponse.ok(plans.listBudgets(uid, ledgerId, periodType, periodKey));
    }

    @PutMapping("/budgets")
    public ApiResponse<Object> putBudgets(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(plans.putBudgets(uid, ledgerId, body));
    }
}
