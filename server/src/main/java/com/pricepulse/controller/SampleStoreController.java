package com.pricepulse.controller;

import com.pricepulse.dto.SampleRaiseRequest;
import com.pricepulse.dto.SampleSaleRequest;
import com.pricepulse.dto.SampleStoreResponse;
import com.pricepulse.service.SampleStoreFront;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** The Sample Store: reading it is public like any shop; /api/admin/** is for the ADMIN role only (SecurityConfig). */
@RestController
public class SampleStoreController {

    private final SampleStoreFront front;

    public SampleStoreController(SampleStoreFront front) {
        this.front = front;
    }

    @GetMapping("/api/sample-store")
    public SampleStoreResponse show() {
        return front.show();
    }

    @PostMapping("/api/admin/sample-store/raise")
    public SampleStoreResponse raise(@RequestBody SampleRaiseRequest request) {
        return front.raise(request);
    }

    @PostMapping("/api/admin/sample-store/sale")
    public SampleStoreResponse startSale(@RequestBody SampleSaleRequest request) {
        return front.startSale(request);
    }

    @PostMapping("/api/admin/sample-store/reset")
    public SampleStoreResponse reset() {
        return front.reset();
    }
}
