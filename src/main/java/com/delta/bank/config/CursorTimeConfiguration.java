package com.delta.bank.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class CursorTimeConfiguration {

    @Bean
    public Clock cursorClock() {
        return Clock.systemUTC();
    }
}