package com.apigw.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * A dummy downstream service. The same image runs as users-, orders- and products-service,
 * selected by the SERVICE_NAME environment variable.
 */
@SpringBootApplication
public class BackendServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(BackendServiceApplication.class, args);
    }
}
