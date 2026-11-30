package com.pricepulse.controller;

import com.pricepulse.dto.ComparisonResponse;
import com.pricepulse.dto.ProductHistoryResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.service.ProductService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** GET /api/products/{id}/verdict, /history?days= (SDS 6) and /compare (cross-store comparison). Shopper role. */
@RestController
@RequestMapping("/api/products/{id}")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping("/verdict")
    public VerdictResponse verdict(@PathVariable("id") Long productId) {
        return productService.latestVerdict(productId);
    }

    @GetMapping("/history")
    public ProductHistoryResponse history(@PathVariable("id") Long productId,
                                          @RequestParam(name = "days", defaultValue = "30") int days) {
        return productService.history(productId, days);
    }

    /** The same product at other stores, cheapest first. */
    @GetMapping("/compare")
    public List<ComparisonResponse> compare(@PathVariable("id") Long productId) {
        return productService.compare(productId);
    }
}
