package com.smartreading;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@SpringBootApplication
@EnableAsync
public class SmartReadingApplication {
    public static void main(String[] args) {
        SpringApplication.run(SmartReadingApplication.class, args);
    }
}
