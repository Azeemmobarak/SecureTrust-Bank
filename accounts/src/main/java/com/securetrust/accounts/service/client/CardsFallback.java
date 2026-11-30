package com.securetrust.accounts.service.client;

import com.securetrust.accounts.dto.CardsDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

@Component
@HttpServiceFallback(value = CardsFallback.class, group = "cards")
public class CardsFallback {

    private static final Logger logger = LoggerFactory.getLogger(CardsFallback.class);

    public ResponseEntity<CardsDto> fetchCardDetails(String mobileNumber) {

        logger.error(
                "Cards service fallback triggered for mobileNumber: {}",
                mobileNumber
        );

        return null;
    }
}