package com.pricepulse.controller;

import com.pricepulse.dto.ComparisonResponse;
import com.pricepulse.dto.ProductHistoryResponse;
import com.pricepulse.dto.ProductSummaryResponse;
import com.pricepulse.dto.TrackedPriceResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.service.ProductService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * GET /api/products/{id}/verdict, /history?days= (SDS 6), /compare (cross-store comparison)
 * and /api/products/search (the dashboard's Compare tab). Shopper role.
 */
@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductService productService;

    public ProductController(ProductService productService) {
        this.productService = productService;
    }

    @GetMapping("/{id}/verdict")
    public VerdictResponse verdict(@PathVariable("id") Long productId) {
        return productService.latestVerdict(productId);
    }

    @GetMapping("/{id}/history")
    public ProductHistoryResponse history(@PathVariable("id") Long productId,
                                          @RequestParam(name = "days", defaultValue = "30") int days) {
        return productService.history(productId, days);
    }

    /** The same product at other stores, cheapest first. */
    @GetMapping("/{id}/compare")
    public List<ComparisonResponse> compare(@PathVariable("id") Long productId) {
        return productService.compare(productId);
    }

    /** The newest price and verdict of up to 100 products, e.g. ?ids=3,8,12 (the extension's background sync). */
    @GetMapping("/latest")
    public List<TrackedPriceResponse> latest(@RequestParam(name = "ids") List<Long> productIds) {
        return productService.latestPrices(productIds);
    }

    /** Search with optional filters, e.g. ?q=speaker&verdict=GENUINE&store=Daraz&sort=lowest */
    @GetMapping("/search")
    public List<ProductSummaryResponse> search(@RequestParam(name = "q", required = false) String query,
                                               @RequestParam(name = "store", required = false) String store,
                                               @RequestParam(name = "verdict", required = false) String verdict,
                                               @RequestParam(name = "sort", required = false) String sort) {
        return productService.search(query, store, verdict, sort);
    }
}
