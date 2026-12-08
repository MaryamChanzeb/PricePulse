package com.pricepulse.controller;

import com.pricepulse.dto.AdminDashboardResponse;
import com.pricepulse.dto.AdminOverviewResponse;
import com.pricepulse.dto.AdminSummaryResponse;
import com.pricepulse.dto.ArchiveLookupResponse;
import com.pricepulse.dto.DecisionRequest;
import com.pricepulse.dto.DiscoveryResponse;
import com.pricepulse.dto.ExtensionUserResponse;
import com.pricepulse.dto.TrackerRunResponse;
import com.pricepulse.dto.UserProductResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.dto.FlaggedObservationResponse;
import com.pricepulse.dto.StoreRequest;
import com.pricepulse.dto.StoreResponse;
import com.pricepulse.dto.StoreStatusRequest;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.security.AuthenticatedUser;
import com.pricepulse.service.AdminInsightsService;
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
    private final AdminInsightsService insightsService;

    public AdminController(AdminService adminService, AdminInsightsService insightsService) {
        this.adminService = adminService;
        this.insightsService = insightsService;
    }

    /** KPI cards of the admin dashboard. */
    @GetMapping("/overview")
    public AdminOverviewResponse overview(@AuthenticationPrincipal AuthenticatedUser caller) {
        return insightsService.overview(caller.id());
    }

    /** The Overview dashboard: KPI cards, daily activity, top products and stores, moderation. */
    @GetMapping("/dashboard")
    public AdminDashboardResponse dashboard(@AuthenticationPrincipal AuthenticatedUser caller) {
        return insightsService.dashboard(caller.id());
    }

    /** The products one shopper's extension recorded, most recent first. */
    @GetMapping("/extension-users/{id}/products")
    public List<UserProductResponse> userProducts(@AuthenticationPrincipal AuthenticatedUser caller,
                                                  @PathVariable("id") Long userId) {
        return insightsService.productsOf(caller.id(), userId);
    }

    /** Shoppers and their Chrome extension activity (usage time, products viewed, prices sent, last activity). */
    @GetMapping("/extension-users")
    public List<ExtensionUserResponse> extensionUsers(@AuthenticationPrincipal AuthenticatedUser caller) {
        return insightsService.extensionUsers(caller.id());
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

    // ---------- automatic tracker: run now instead of waiting (for testing and for the admin) ----------

    /** Re-reads every watched or recently seen product page now (normally every 6 hours). */
    @PostMapping("/tracker/run")
    public TrackerRunResponse runTracker(@AuthenticationPrincipal AuthenticatedUser caller) {
        return adminService.runTracker(caller.id());
    }

    /** Looks for older prices of one product in the Internet Archive now (normally after its first visit). */
    @PostMapping("/products/{id}/archive-lookup")
    public ArchiveLookupResponse archiveLookup(@AuthenticationPrincipal AuthenticatedUser caller,
                                               @PathVariable("id") Long productId) {
        return adminService.archiveLookup(caller.id(), productId);
    }

    /** Works out a product's verdict again from its current history (normally only a new price changes it). */
    @PostMapping("/products/{id}/reanalyse")
    public VerdictResponse reanalyse(@AuthenticationPrincipal AuthenticatedUser caller, @PathVariable("id") Long productId) {
        return adminService.reanalyse(caller.id(), productId);
    }

    /** Reads up to 20 more products of one shop from its sitemap now (normally when the shop is first seen). */
    @PostMapping("/stores/{id}/discover")
    public DiscoveryResponse discover(@AuthenticationPrincipal AuthenticatedUser caller, @PathVariable("id") Long storeId) {
        return adminService.discover(caller.id(), storeId);
    }
}
