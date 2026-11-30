package com.pricepulse.controller;

import com.pricepulse.dto.AdminSummaryResponse;
import com.pricepulse.dto.DecisionRequest;
import com.pricepulse.dto.FlaggedObservationResponse;
import com.pricepulse.dto.StoreRequest;
import com.pricepulse.dto.StoreResponse;
import com.pricepulse.dto.StoreStatusRequest;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.security.AuthenticatedUser;
import com.pricepulse.service.AdminService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/** /api/admin/** (SDS 6). ADMIN role only; a shopper gets 403 "Access denied for your role" (FR-06). */
@RestController
@RequestMapping("/api/admin")
public class AdminController {

    private final AdminService adminService;

    public AdminController(AdminService adminService) {
        this.adminService = adminService;
    }

    @GetMapping("/flagged")
    public List<FlaggedObservationResponse> flagged(@AuthenticationPrincipal AuthenticatedUser caller) {
        return adminService.flagged(caller.id());
    }

    @PutMapping("/observations/{id}")
    public Map<String, ObservationStatus> decide(@AuthenticationPrincipal AuthenticatedUser caller,
                                                 @PathVariable("id") Long observationId,
                                                 @Valid @RequestBody DecisionRequest request) {
        return Map.of("status", adminService.decide(caller.id(), observationId, request.decision()));
    }

    @GetMapping("/stores")
    public List<StoreResponse> stores(@AuthenticationPrincipal AuthenticatedUser caller) {
        return adminService.stores(caller.id());
    }

    @PostMapping("/stores")
    @ResponseStatus(HttpStatus.CREATED)
    public StoreResponse addStore(@AuthenticationPrincipal AuthenticatedUser caller, @Valid @RequestBody StoreRequest request) {
        return adminService.addStore(caller.id(), request.name(), request.domain(), request.currency());
    }

    @PutMapping("/stores/{id}")
    public StoreResponse setSupported(@AuthenticationPrincipal AuthenticatedUser caller, @PathVariable("id") Long storeId,
                                      @Valid @RequestBody StoreStatusRequest request) {
        return adminService.setSupported(caller.id(), storeId, request.supported());
    }

    @GetMapping("/summary")
    public AdminSummaryResponse summary(@AuthenticationPrincipal AuthenticatedUser caller) {
        return adminService.summary(caller.id());
    }
}
