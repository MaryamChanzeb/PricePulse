package com.pricepulse.controller;

import com.pricepulse.dto.CardObservationRequest;
import com.pricepulse.dto.CardObservationResponse;
import com.pricepulse.dto.ObservationRequest;
import com.pricepulse.dto.ObservationResponse;
import com.pricepulse.security.AuthenticatedUser;
import com.pricepulse.service.CardObservationService;
import com.pricepulse.service.ObservationService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * POST /api/observations (SDS 6). AFTER the refactoring of slice Z8 (docs/refactoring.md):
 * like every controller it now only receives the request, calls ONE service method and returns JSON.
 * The rules live in ObservationService; the controller no longer touches any repository.
 */
@RestController
@RequestMapping("/api/observations")
public class ObservationController {

    private final ObservationService observationService;
    private final CardObservationService cardObservationService;

    public ObservationController(ObservationService observationService, CardObservationService cardObservationService) {
        this.observationService = observationService;
        this.cardObservationService = cardObservationService;
    }

    @PostMapping
    public ObservationResponse submit(@AuthenticationPrincipal AuthenticatedUser caller,
                                      @RequestBody ObservationRequest request) {
        return observationService.record(caller.id(), request);
    }

    /** Passive tracking: the prices on the product cards of the shop page the shopper is browsing. */
    @PostMapping("/cards")
    public CardObservationResponse cards(@AuthenticationPrincipal AuthenticatedUser caller,
                                         @RequestBody CardObservationRequest request) {
        return cardObservationService.record(caller.id(), request);
    }
}
