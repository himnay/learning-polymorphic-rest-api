package com.org.learning.payment.handler;

import com.org.learning.payment.web.dto.NetBankingPaymentRequest;
import com.org.learning.payment.web.dto.PaymentRequest;
import com.org.learning.payment.web.dto.PaymentResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.UUID;

@Slf4j
@Component
public class NetBankingPaymentHandler implements PaymentHandler<NetBankingPaymentRequest> {

    @Override
    public boolean supports(PaymentRequest request) {
        return request instanceof NetBankingPaymentRequest;
    }

    @Override
    public PaymentResponse handle(NetBankingPaymentRequest request) {
        // not the bank code: any text is accepted there, even a card number or a line break
        log.info("Initiating net-banking redirect of {}", request.amount());
        return new PaymentResponse(UUID.randomUUID(), request.type(), request.amount(), "REDIRECT_INITIATED");
    }
}
