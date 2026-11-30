package com.securetrust.accounts.service.client;

import com.securetrust.accounts.dto.LoansDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cloud.client.circuitbreaker.httpservice.HttpServiceFallback;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

@Component
@HttpServiceFallback(value = LoansFallback.class, group = "loans")
public class LoansFallback {

    private static final Logger logger = LoggerFactory.getLogger(LoansFallback.class);

    public ResponseEntity<LoansDto> fetchLoanDetails(String mobileNumber) {

        logger.error(
                "Loans service fallback triggered for mobileNumber: {}",
                mobileNumber
        );

        return null;
    }
}
