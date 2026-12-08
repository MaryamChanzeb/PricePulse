package com.pricepulse.service;

import com.pricepulse.dto.CardObservationRequest;
import com.pricepulse.dto.CardObservationRequest.Card;
import com.pricepulse.dto.CardObservationResponse;
import com.pricepulse.dto.ObservationRequest;
import com.pricepulse.dto.ObservationResponse;
import com.pricepulse.dto.VerdictResponse;
import com.pricepulse.exception.PriceValidationException;
import com.pricepulse.exception.ValidationException;
import com.pricepulse.model.ObservationStatus;
import com.pricepulse.service.ObservationService.Origin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Passive tracking from the product cards of a shop page (POST /api/observations/cards). */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class CardObservationServiceTest {

    private static final String PAGE = "https://outfitters.com.pk/collections/men";

    @Mock private ObservationService observationService;
    private CardObservationService service;

    @BeforeEach
    void setUp() {
        service = new CardObservationService(observationService);
        when(observationService.record(any(), any(), eq(Origin.CARD))).thenAnswer(call -> {
            ObservationRequest request = call.getArgument(1);
            if (request.price().equals("abc")) {
                throw new PriceValidationException();
            }
            return new ObservationResponse(1L, 50L, request.title(), ObservationStatus.ACCEPTED, false, "Price recorded",
                    VerdictResponse.notAnalysedYet(50L));
        });
    }

    private static Card card(String url, String price, String was) {
        return new Card(url, null, "Shirt", null, price, was, "PKR");
    }

    @Test
    void everyCardIsRecordedWithAPlaceholderSkuWhetherOnSaleOrNot() {
        CardObservationResponse reply = service.record(1L, new CardObservationRequest(PAGE, List.of(
                card("https://outfitters.com.pk/products/f0187-612?variant=3", "5490", null),
                card("https://outfitters.com.pk/products/f0395-101", "3690", "7490"))));

        assertThat(reply.recorded()).isEqualTo(2);
        ArgumentCaptor<ObservationRequest> sent = ArgumentCaptor.forClass(ObservationRequest.class);
        verify(observationService, times(2)).record(eq(1L), sent.capture(), eq(Origin.CARD));
        assertThat(sent.getAllValues().get(0).url()).isEqualTo("https://outfitters.com.pk/products/f0187-612");
        assertThat(sent.getAllValues().get(0).sku()).isEqualTo("page:/products/f0187-612");
        assertThat(sent.getAllValues().get(0).discountBadgeShown()).isFalse();
        assertThat(sent.getAllValues().get(1).discountBadgeShown()).isTrue();
        assertThat(reply.results()).extracting(CardObservationResponse.Result::productId).containsExactly(50L, 50L);
    }

    @Test
    void aBadCardIsReportedAndTheOthersAreStillRecorded() {
        CardObservationResponse reply = service.record(1L, new CardObservationRequest(PAGE, List.of(
                card("https://outfitters.com.pk/products/a", "abc", null),
                card("https://daraz.pk/products/b", "100", null),
                card("https://outfitters.com.pk/products/c", "100", null),
                card("https://outfitters.com.pk/products/c", "100", null))));

        assertThat(reply.recorded()).isEqualTo(1);
        assertThat(reply.results()).extracting(CardObservationResponse.Result::error).containsExactly(
                "Invalid price", "The card links to another shop", null, "The same product was sent twice");
        verify(observationService, never()).record(any(), argThat(r -> r.url().contains("daraz")), any());
    }

    @Test
    void tooManyCardsOrPagesTooQuicklyAreRefused() {
        List<Card> many = new ArrayList<>();
        for (int i = 0; i <= CardObservationService.MAX_CARDS; i++) {
            many.add(card("https://outfitters.com.pk/products/p" + i, "100", null));
        }
        assertThatThrownBy(() -> service.record(1L, new CardObservationRequest(PAGE, many)))
                .isInstanceOf(ValidationException.class);

        service.record(2L, new CardObservationRequest(PAGE, many.subList(0, 3)));
        assertThatThrownBy(() -> service.record(2L, new CardObservationRequest(PAGE, many.subList(3, 6))))
                .hasMessageContaining("wait a moment");
        assertThatThrownBy(() -> service.record(3L, new CardObservationRequest(PAGE, List.of())))
                .isInstanceOf(ValidationException.class);
    }
}
