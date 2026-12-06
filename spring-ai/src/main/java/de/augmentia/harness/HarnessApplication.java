package de.augmentia.harness;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Spring Boot entry point for the Spring AI variant.
 *
 * <p>Spring Boot owns the embedded server, dependency injection and MVC. The
 * agent loop and its safety controls remain in the framework-free core.</p>
 */
@SpringBootApplication
public class HarnessApplication {

    public static void main(String[] args) {
        SpringApplication.run(HarnessApplication.class, args);
    }
}
