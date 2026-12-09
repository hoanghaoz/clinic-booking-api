package com.se100.clinic.appointment;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({BookingProperties.class, WaitlistProperties.class})
class AppointmentConfig {}
