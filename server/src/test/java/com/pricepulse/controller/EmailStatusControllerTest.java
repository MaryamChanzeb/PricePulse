package com.pricepulse.controller;

import com.pricepulse.TestUsers;
import com.pricepulse.config.SecurityConfig;
import com.pricepulse.security.JwtService;
import com.pricepulse.service.AlertEmailService;
import com.pricepulse.service.EmailSender;
import com.pricepulse.service.NotificationService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** GET /api/notifications/email-status: the Alerts tab shows whether alert e-mails are on, and to which address. */
@WebMvcTest(controllers = NotificationController.class)
@Import({SecurityConfig.class, JwtService.class})
@TestPropertySource(properties = "pricepulse.jwt.secret=" + TestUsers.SECRET)
class EmailStatusControllerTest {

    @Autowired private MockMvc mvc;
    @Autowired private JwtService jwtService;
    @MockitoBean private NotificationService notificationService;
    @MockitoBean private EmailSender emailSender;
    @MockitoBean private AlertEmailService alertEmailService;

    @Test
    void shopperSeesStatusAndOwnAddress() throws Exception {
        when(emailSender.isEnabled()).thenReturn(false);
        when(emailSender.mode()).thenReturn(EmailSender.Mode.LOG);
        when(emailSender.from()).thenReturn("pricepulse.pk@gmail.com");
        String token = jwtService.createToken(TestUsers.shopper(1L, "sara@mail.pk"));
        mvc.perform(get("/api/notifications/email-status").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(true))
                .andExpect(jsonPath("$.mode").value("LOG"))
                .andExpect(jsonPath("$.from").value("pricepulse.pk@gmail.com"))
                .andExpect(jsonPath("$.address").value("sara@mail.pk"));
    }

    @Test
    void testAlertGoesToTheCallersOwnAddress() throws Exception {
        when(emailSender.mode()).thenReturn(EmailSender.Mode.SMTP);
        when(emailSender.from()).thenReturn("pricepulse.pk@gmail.com");
        when(alertEmailService.sendTest(1L, "sara@mail.pk")).thenReturn(true);
        String token = jwtService.createToken(TestUsers.shopper(1L, "sara@mail.pk"));
        mvc.perform(post("/api/notifications/email-test").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.delivered").value(true))
                .andExpect(jsonPath("$.address").value("sara@mail.pk"));
    }

    @Test
    void needsLogin() throws Exception {
        mvc.perform(get("/api/notifications/email-status")).andExpect(status().isUnauthorized());
    }
}
