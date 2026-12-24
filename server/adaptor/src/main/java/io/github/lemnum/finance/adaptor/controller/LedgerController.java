package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.usecase.LedgerService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/ledgers")
public class LedgerController {
    private final LedgerService ledgers;

    public LedgerController(LedgerService ledgers) {
        this.ledgers = ledgers;
    }

    @GetMapping
    public ApiResponse<Object> list(@RequestAttribute("uid") String uid) {
        return ApiResponse.ok(ledgers.listLedgers(uid));
    }

    @PostMapping
    public ApiResponse<Object> create(@RequestAttribute("uid") String uid, @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(ledgers.createLedger(uid, body));
    }

    @GetMapping("/{ledgerId}")
    public ApiResponse<Object> get(@RequestAttribute("uid") String uid, @PathVariable String ledgerId) {
        return ApiResponse.ok(ledgers.getLedger(uid, ledgerId));
    }

    @PatchMapping("/{ledgerId}")
    public ApiResponse<Object> patch(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                     @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(ledgers.patchLedger(uid, ledgerId, body));
    }

    @PostMapping("/{ledgerId}/archive")
    public ApiResponse<Object> archive(@RequestAttribute("uid") String uid, @PathVariable String ledgerId) {
        return ApiResponse.ok(ledgers.archiveLedger(uid, ledgerId));
    }

    @GetMapping("/{ledgerId}/members")
    public ApiResponse<Object> members(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                       @RequestParam(required = false) String status) {
        return ApiResponse.ok(ledgers.listMembers(uid, ledgerId, status));
    }

    @PatchMapping("/{ledgerId}/members/{memberId}")
    public ApiResponse<Object> changeMember(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String memberId, @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(ledgers.changeMemberRole(uid, ledgerId, memberId, body));
    }

    @DeleteMapping("/{ledgerId}/members/{memberId}")
    public ApiResponse<Object> removeMember(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String memberId) {
        ledgers.removeMember(uid, ledgerId, memberId);
        return ApiResponse.<Object>ok(null);
    }

    @PutMapping("/{ledgerId}/members/{memberId}/remark")
    public ApiResponse<Object> putMemberRemark(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                               @PathVariable String memberId,
                                               @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(ledgers.putMemberRemark(uid, ledgerId, memberId, body));
    }

    @PostMapping("/{ledgerId}/leave")
    public ApiResponse<Object> leave(@RequestAttribute("uid") String uid, @PathVariable String ledgerId) {
        ledgers.leaveLedger(uid, ledgerId);
        return ApiResponse.<Object>ok(null);
    }

    @PostMapping("/{ledgerId}/transfer-owner")
    public ApiResponse<Object> transferOwner(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                             @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(ledgers.transferOwner(uid, ledgerId, body));
    }

    @GetMapping("/{ledgerId}/roles")
    public ApiResponse<Object> roles(@RequestAttribute("uid") String uid, @PathVariable String ledgerId) {
        return ApiResponse.ok(ledgers.getRoles(uid, ledgerId));
    }

    @PutMapping("/{ledgerId}/roles/{roleCode}/permissions/{permCode}")
    public ApiResponse<Object> putRolePermission(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                                 @PathVariable String roleCode, @PathVariable String permCode,
                                                 @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(ledgers.putRolePermission(uid, ledgerId, roleCode, permCode, body));
    }

    @PostMapping("/{ledgerId}/invites")
    public ApiResponse<Object> createInvite(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(ledgers.createInvite(uid, ledgerId, body));
    }

    @GetMapping("/{ledgerId}/invites")
    public ApiResponse<Object> listInvites(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                           @RequestParam(required = false) String status) {
        return ApiResponse.ok(ledgers.listInvites(uid, ledgerId, status));
    }

    @PostMapping("/{ledgerId}/invites/{inviteId}/revoke")
    public ApiResponse<Object> revokeInvite(@RequestAttribute("uid") String uid, @PathVariable String ledgerId,
                                            @PathVariable String inviteId) {
        return ApiResponse.ok(ledgers.revokeInvite(uid, ledgerId, inviteId));
    }
}
