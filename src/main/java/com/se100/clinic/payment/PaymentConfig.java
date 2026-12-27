package com.se100.clinic.payment;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({VnpayProperties.class, SepayProperties.class})
class PaymentConfig {}
