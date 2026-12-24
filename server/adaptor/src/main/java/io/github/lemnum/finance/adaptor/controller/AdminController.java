package io.github.lemnum.finance.adaptor.controller;

import io.github.lemnum.finance.adaptor.web.ApiResponse;
import io.github.lemnum.finance.application.usecase.AdminService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final AdminService admin;

    public AdminController(AdminService admin) {
        this.admin = admin;
    }

    @GetMapping("/overview")
    public ApiResponse<Object> overview(@RequestAttribute("uid") String uid) {
        return ApiResponse.ok(admin.overview(uid));
    }

    @GetMapping("/users")
    public ApiResponse<Object> listUsers(@RequestAttribute("uid") String uid, @RequestParam Map<String, String> params) {
        return ApiResponse.ok(admin.listUsers(uid, params));
    }

    @GetMapping("/users/{userId}")
    public ApiResponse<Object> getUser(@RequestAttribute("uid") String uid, @PathVariable String userId) {
        return ApiResponse.ok(admin.getUser(uid, userId));
    }

    @PatchMapping("/users/{userId}/status")
    public ApiResponse<Object> updateStatus(@RequestAttribute("uid") String uid, @PathVariable String userId,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(admin.updateUserStatus(uid, userId, body));
    }

    @PutMapping("/users/{userId}/roles")
    public ApiResponse<Object> assignRoles(@RequestAttribute("uid") String uid, @PathVariable String userId,
                                           @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(admin.assignRoles(uid, userId, body));
    }

    @PutMapping("/users/{userId}/capabilities")
    public ApiResponse<Object> putCapabilities(@RequestAttribute("uid") String uid, @PathVariable String userId,
                                               @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(admin.putCapabilities(uid, userId, body));
    }

    @GetMapping("/config")
    public ApiResponse<Object> getConfig(@RequestAttribute("uid") String uid) {
        return ApiResponse.ok(admin.getConfig(uid));
    }

    @PutMapping("/config/{configKey}")
    public ApiResponse<Object> putConfig(@RequestAttribute("uid") String uid, @PathVariable String configKey,
                                         @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(admin.putConfig(uid, configKey, body));
    }

    @GetMapping("/registration-invites")
    public ApiResponse<Object> listInvites(@RequestAttribute("uid") String uid, @RequestParam Map<String, String> params) {
        return ApiResponse.ok(admin.listRegInvites(uid, params));
    }

    @PostMapping("/registration-invites")
    public ApiResponse<Object> createInvite(@RequestAttribute("uid") String uid,
                                            @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(admin.createRegInvite(uid, body));
    }

    @PostMapping("/registration-invites/{inviteId}/revoke")
    public ApiResponse<Object> revokeInvite(@RequestAttribute("uid") String uid, @PathVariable String inviteId) {
        return ApiResponse.ok(admin.revokeRegInvite(uid, inviteId));
    }

    @GetMapping("/admin-logs")
    public ApiResponse<Object> adminLogs(@RequestAttribute("uid") String uid, @RequestParam Map<String, String> params) {
        return ApiResponse.ok(admin.listAdminLogs(uid, params));
    }

    @GetMapping("/ledger-role-templates")
    public ApiResponse<Object> roleTemplates(@RequestAttribute("uid") String uid) {
        return ApiResponse.ok(admin.getRoleTemplates(uid));
    }

    @PutMapping("/ledger-role-templates/{roleCode}/permissions/{permCode}")
    public ApiResponse<Object> putRoleTemplate(@RequestAttribute("uid") String uid, @PathVariable String roleCode,
                                               @PathVariable String permCode,
                                               @RequestBody(required = false) Map<String, Object> body) {
        return ApiResponse.ok(admin.putRoleTemplatePermission(uid, roleCode, permCode, body));
    }
}
