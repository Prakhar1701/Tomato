package com.prakhar.tomato.payments;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PaymentWebhookProperties.class)
public class PaymentWebhookConfiguration {
    @Bean
    Clock paymentWebhookClock() {
        return Clock.systemUTC();
    }
}
