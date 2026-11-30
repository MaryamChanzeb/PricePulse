package com.pricepulse.controller;

import com.pricepulse.dto.ObservationRequest;
import com.pricepulse.dto.ObservationResponse;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.model.Role;
import com.pricepulse.security.AuthenticatedUser;
import com.pricepulse.service.ObservationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * After the Z8 refactoring the controller has one job: pass the caller's id (from the token) and the request
 * to ObservationService and return its answer. The behaviour tests moved to ObservationServiceTest.
 */
@ExtendWith(MockitoExtension.class)
class ObservationControllerTest {

    @Mock
    private ObservationService observationService;

    @InjectMocks
    private ObservationController controller;

    @Test
    void passesTheCallerIdFromTheTokenAndTheRequestToTheService() {
        AuthenticatedUser caller = new AuthenticatedUser(7L, "sara@mail.pk", Role.SHOPPER);
        ObservationRequest request = new ObservationRequest("https://www.daraz.pk/products/x-i1.html", "1", "X", null,
                "100", null, false, "PKR");
        ObservationResponse answer = new ObservationResponse(1L, 2L, "X", ObservationStatus.ACCEPTED, false, "Price recorded", null);
        when(observationService.record(7L, request)).thenReturn(answer);

        assertThat(controller.submit(caller, request)).isSameAs(answer);
        verify(observationService).record(7L, request);
        verifyNoMoreInteractions(observationService);
    }
}
