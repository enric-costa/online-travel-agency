package com.ota;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot entry point and composition root: the single place where concrete
 * implementations are wired to domain ports.
 */
@SpringBootApplication
public class OtaApplication {

    public static void main(String[] args) {
        SpringApplication.run(OtaApplication.class, args);
    }
}
