package com.org.learning.payment.handler;

import com.org.learning.payment.web.dto.PaymentRequest;
import com.org.learning.payment.web.dto.PaymentResponse;

/**
 * Strategy for processing one concrete payment shape. A new payment method brings its own
 * {@code @Component}; the existing handlers stay untouched.
 */
public interface PaymentHandler<T extends PaymentRequest> {

    /** Whether this strategy processes the given request's concrete type. */
    boolean supports(PaymentRequest request);

    /** Process the payment and return the response with the discriminator echoed. */
    PaymentResponse handle(T request);
}
