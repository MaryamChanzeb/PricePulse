package com.pricepulse.controller;

import com.pricepulse.TestUsers;
import com.pricepulse.config.SecurityConfig;
import com.pricepulse.dto.SampleProductResponse;
import com.pricepulse.dto.SampleStoreResponse;
import com.pricepulse.model.Verdict;
import com.pricepulse.security.JwtService;
import com.pricepulse.service.SampleStoreFront;
import com.pricepulse.tracker.PageProduct;
import com.pricepulse.tracker.SampleStorePageReader;
import org.jsoup.Jsoup;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.net.URI;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The Sample Store's pages and admin steps behind the real security rules. */
@WebMvcTest(controllers = {SampleStoreController.class, SampleStorePageController.class})
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = "pricepulse.jwt.secret=" + TestUsers.SECRET)
class SampleStoreControllerTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwtService;
    @MockitoBean private SampleStoreFront front;

    @BeforeEach
    void setUp() {
        SampleStoreResponse store = new SampleStoreResponse("Zaydan", "5",
                new SampleStoreResponse.Sale("12.12 <script>alert(1)</script>", LocalDate.of(2026, 12, 12)),
                List.of(new SampleProductResponse(1L, "leather-loafers", "Zaydan Leather Loafers", "Footwear", "Leather.",
                        "/sample-store/zaydan/leather-loafers.html", "https://images.unsplash.com/photo-1", "/sample-store/zaydan/img/leather-loafers.svg",
                        new BigDecimal("6500"), new BigDecimal("6800"), new BigDecimal("8900"), 24, "SALE",
                        Verdict.PRICE_HIKE_BEFORE_SALE, null)));
        when(front.show()).thenReturn(store);
        when(front.raise(any())).thenReturn(store);
    }

    @Test
    void theShopIsPublicButOnlyAnAdminCanChangeIt() throws Exception {
        mvc.perform(get("/api/sample-store")).andExpect(status().isOk()).andExpect(jsonPath("$.products[0].wasPrice").value(8900));
        String shopper = "Bearer " + jwtService.createToken(TestUsers.shopper(1L, "s@pp.pk"));
        for (String step : List.of("raise", "sale", "reset")) {
            mvc.perform(post("/api/admin/sample-store/" + step).contentType(MediaType.APPLICATION_JSON).content("{}"))
                    .andExpect(status().isUnauthorized());
            mvc.perform(post("/api/admin/sample-store/" + step).header("Authorization", shopper)
                    .contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
        }
        verify(front, never()).reset();
        mvc.perform(post("/api/admin/sample-store/raise")
                .header("Authorization", "Bearer " + jwtService.createToken(TestUsers.admin(2L, "a@pp.pk")))
                .contentType(MediaType.APPLICATION_JSON).content("{\"sku\":\"leather-loafers\"}")).andExpect(status().isOk());
    }

    @Test
    void theProductPageCanBeReadLikeAnyShopPageAndTheSaleNameIsEscaped() throws Exception {
        String html = mvc.perform(get("/sample-store/zaydan/leather-loafers.html")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();

        PageProduct read = new SampleStorePageReader().read(Jsoup.parse(html),
                URI.create("http://localhost:8080/sample-store/zaydan/leather-loafers.html")).orElseThrow();
        assertThat(read.sku()).isEqualTo("leather-loafers");
        assertThat(read.price()).isEqualByComparingTo("6800");
        assertThat(read.claimedOriginalPrice()).isEqualByComparingTo("8900");
        assertThat(html).contains("12 December 2026").contains("&lt;script&gt;").doesNotContain("<script>alert");
    }

    @Test
    void theGridLinksToTheProductsAndAnUnknownProductIs404() throws Exception {
        String html = mvc.perform(get("/sample-store/zaydan/")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(Jsoup.parse(html).select(".card a[href=/sample-store/zaydan/leather-loafers.html]")).hasSize(2);
        mvc.perform(get("/sample-store/zaydan/iphone.html")).andExpect(status().isNotFound());
    }
}
