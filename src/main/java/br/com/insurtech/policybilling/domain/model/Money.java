package br.com.insurtech.policybilling.domain.model;

import br.com.insurtech.policybilling.domain.exception.DomainException;
import java.math.BigDecimal;
import java.math.RoundingMode;

public final class Money {
    private Money() {}

    public static BigDecimal positive(BigDecimal amount, String field) {
        if (amount == null || amount.signum() <= 0) {
            throw new DomainException(field + " must be greater than zero");
        }
        try {
            BigDecimal normalized = amount.setScale(2, RoundingMode.UNNECESSARY);
            if (normalized.precision() > 10) {
                throw new ArithmeticException("precision");
            }
            return normalized;
        } catch (ArithmeticException ex) {
            throw new DomainException(field + " must fit NUMERIC(10,2) without rounding");
        }
    }
}

