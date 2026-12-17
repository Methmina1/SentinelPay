package com.sentinelpay.backend.transfer.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransferRequestValidationTests {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final UUID sender = UUID.randomUUID();
    private final UUID recipient = UUID.randomUUID();

    @Test
    void validRequestHasNoViolations() {
        Set<ConstraintViolation<TransferRequest>> violations =
                validator.validate(new TransferRequest(sender, recipient, 100));

        assertTrue(violations.isEmpty());
    }

    @Test
    void missingAccountIdsAndNonPositiveAmountsAreRejected() {
        assertEquals(3, validator.validate(new TransferRequest(null, null, 0)).size());

        Set<ConstraintViolation<TransferRequest>> negative =
                validator.validate(new TransferRequest(sender, recipient, -1));
        assertEquals(1, negative.size());
        assertTrue(negative.iterator().next().getPropertyPath().toString()
                .contains("amountMinor"));
    }
}
