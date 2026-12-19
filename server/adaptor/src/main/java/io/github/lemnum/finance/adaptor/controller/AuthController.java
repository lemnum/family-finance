package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.usecase.AuthService;
import io.github.lemnum.finance.application.usecase.LedgerService;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
public class AuthController {
    private final AuthService auth;
    private final LedgerService ledgerService;

    public AuthController(AuthService auth, LedgerService ledgerService) {
        this.auth = auth;
        this.ledgerService = ledgerService;
    }

    private static String clientIp(HttpServletRequest req) {
        String xff = req.getHeader("X-Forwarded-For");
        if (xff != null && !xff.isBlank()) return xff.split(",")[0].trim();
        return req.getRemoteAddr();
    }

    @GetMapping("/auth/captcha")
    public ApiResponse<Object> captcha() {
        return ApiResponse.ok(auth.captcha());
    }

    @PostMapping("/auth/sms/send")
    public ApiResponse<Object> smsSend(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
        return ApiResponse.ok(auth.smsSend(body, clientIp(req)));
    }

    @PostMapping("/auth/login/silent")
    public ApiResponse<Object> loginSilent(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(auth.loginSilent(body));
    }

    @PostMapping("/auth/login/sms")
    public ApiResponse<Object> loginSms(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(auth.loginSms(body));
    }

    @PostMapping("/auth/login/password")
    public ApiResponse<Object> loginPassword(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
        return ApiResponse.ok(auth.loginPassword(body, clientIp(req)));
    }

    @PostMapping("/auth/invite/redeem")
    public ApiResponse<Object> redeem(@RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(auth.redeemInvite(body));
    }

    @GetMapping("/me")
    public ApiResponse<Object> me(@RequestAttribute("uid") String uid) {
        return ApiResponse.ok(auth.me(uid));
    }

    @PatchMapping("/me")
    public ApiResponse<Object> patchMe(@RequestAttribute("uid") String uid, @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(auth.patchMe(uid, body));
    }

    @PutMapping("/me/password")
    public ApiResponse<Object> putPassword(@RequestAttribute("uid") String uid, @RequestBody(required = false) Map<String, Object> body) {
        auth.putPassword(uid, body);
        return ApiResponse.<Object>ok(null);
    }

    @PutMapping("/me/prefs")
    public ApiResponse<Object> putPrefs(@RequestAttribute("uid") String uid, @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(auth.putPrefs(uid, body));
    }

    @GetMapping("/me/ledger-invites")
    public ApiResponse<Object> myInvites(@RequestAttribute("uid") String uid) {
        return ApiResponse.ok(ledgerService.myInvites(uid));
    }

    @PostMapping("/me/ledger-invites/{inviteId}/accept")
    public ApiResponse<Object> acceptInvite(@RequestAttribute("uid") String uid, @PathVariable String inviteId) {
        return ApiResponse.ok(ledgerService.acceptInvite(uid, inviteId));
    }
}
