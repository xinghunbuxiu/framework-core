package io.framework.core;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class FrameworkCoreApplication {
    public static void main(String[] args) {
        SpringApplication.run(FrameworkCoreApplication.class, args);
    }
}
