package com.org.learning.payment;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

import java.util.Map;

@SpringBootApplication
class PaymentApiApplication {

    /** Application entry point. */
    public static void main(String[] args) {
        var application = new SpringApplication(PaymentApiApplication.class);
        // without an active profile, use the `local` section of application.yml
        application.setDefaultProperties(Map.of("spring.profiles.default", "local"));
        application.run(args);
    }
}
