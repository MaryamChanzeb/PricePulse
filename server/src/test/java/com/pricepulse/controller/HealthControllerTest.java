package com.pricepulse.controller;

import com.pricepulse.TestUsers;
import com.pricepulse.config.SecurityConfig;
import com.pricepulse.dto.HealthResponse;
import com.pricepulse.security.JwtService;
import com.pricepulse.service.HealthService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/health works without logging in and answers 503 when the database is down. */
@WebMvcTest(controllers = HealthController.class)
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = "pricepulse.jwt.secret=" + TestUsers.SECRET)
class HealthControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private HealthService healthService;

    @Test
    void healthIsPublicAndUp() throws Exception {
        when(healthService.check()).thenReturn(new HealthResponse("UP", "UP", "1.0.0", Instant.now()));
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.database").value("UP"))
                .andExpect(jsonPath("$.version").value("1.0.0"));
    }

    @Test
    void databaseDownGives503() throws Exception {
        when(healthService.check()).thenReturn(new HealthResponse("DOWN", "DOWN", "1.0.0", Instant.now()));
        mvc.perform(get("/api/health"))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.database").value("DOWN"));
    }
}
