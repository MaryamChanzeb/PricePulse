package com.pricepulse.controller;

import com.pricepulse.dto.HeartbeatRequest;
import com.pricepulse.security.AuthenticatedUser;
import com.pricepulse.service.TelemetryService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Extension usage heartbeat (admin dashboard usage time). Shopper role, like every other extension call. */
@RestController
@RequestMapping("/api/telemetry")
public class TelemetryController {

    private final TelemetryService telemetryService;

    public TelemetryController(TelemetryService telemetryService) {
        this.telemetryService = telemetryService;
    }

    @PostMapping("/heartbeat")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void heartbeat(@AuthenticationPrincipal AuthenticatedUser caller, @RequestBody(required = false) HeartbeatRequest request) {
        telemetryService.heartbeat(caller.id(), request == null ? null : request.activeSeconds());
    }
}
