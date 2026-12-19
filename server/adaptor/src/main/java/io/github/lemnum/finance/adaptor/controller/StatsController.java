package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.usecase.StatsService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ledgers/{ledgerId}")
public class StatsController {
    private final StatsService stats;

    public StatsController(StatsService stats) {
        this.stats = stats;
    }

    @GetMapping("/home")
    public ApiResponse<Object> home(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                    @RequestParam(required = false) String month) {
        return ApiResponse.ok(stats.home(uid, ledgerId, month));
    }

    @GetMapping("/stats/summary")
    public ApiResponse<Object> summary(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @RequestParam Map<String, String> params) {
        return ApiResponse.ok(stats.summary(uid, ledgerId, params));
    }

    @GetMapping("/stats/by-category")
    public ApiResponse<Object> byCategory(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                          @RequestParam Map<String, String> params) {
        return ApiResponse.ok(stats.byCategory(uid, ledgerId, params));
    }

    @GetMapping("/stats/trend")
    public ApiResponse<Object> trend(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                     @RequestParam Map<String, String> params) {
        return ApiResponse.ok(stats.trend(uid, ledgerId, params));
    }

    @GetMapping("/stats/by-owner")
    public ApiResponse<Object> byOwner(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @RequestParam Map<String, String> params) {
        return ApiResponse.ok(stats.byOwner(uid, ledgerId, params));
    }

    @GetMapping("/stats/property")
    public ApiResponse<Object> property(@RequestAttribute("uid") String uid, @PathVariable String ledgerId) {
        return ApiResponse.ok(stats.property(uid, ledgerId));
    }

    @GetMapping("/stats/budget-vs-actual")
    public ApiResponse<Object> budgetVsActual(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                              @RequestParam Map<String, String> params) {
        return ApiResponse.ok(stats.budgetVsActual(uid, ledgerId, params));
    }

    @GetMapping("/events")
    public ApiResponse<Object> events(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @RequestParam Map<String, String> params) {
        return ApiResponse.ok(stats.events(uid, ledgerId, params));
    }

    @PostMapping("/audit/verify")
    public ApiResponse<Object> verify(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                      @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(stats.verify(uid, ledgerId, body));
    }
}
