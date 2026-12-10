package com.delta.bank.bootstrap;

import com.delta.bank.config.CursorTokenProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.data.jpa.repository.config.EnableJpaAuditing;

import com.delta.bank.config.BankTransferProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

// EnableConfigurationProperties:
//  - CursorTokenProperties: Dzięki temu Spring tworzy bean CursorTokenProperties, który później będzie można wstrzyknąć do kodeka.
//  - BankTransferProperties: Dzięki temu Spring tworzy bean BankTransferProperties, który później będzie można wstrzyknąć do serwisu transferu.
@EnableConfigurationProperties({BankTransferProperties.class, CursorTokenProperties.class})

@SpringBootApplication(scanBasePackages = "com.delta.bank")
@EnableJpaAuditing
@org.springframework.data.jpa.repository.config.EnableJpaRepositories(basePackages = "com.delta.bank.domain")
@org.springframework.boot.autoconfigure.domain.EntityScan(basePackages = "com.delta.bank.domain")
public class DeltaApplication {
    public static void main(String[] args) {
        SpringApplication.run(DeltaApplication.class, args);
    }
}
