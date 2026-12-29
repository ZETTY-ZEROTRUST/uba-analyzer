package com.zeti.uba;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableScheduling
@SpringBootApplication
public class UbaWorkerApplication {
    public static void main(String[] args) {
        SpringApplication.run(UbaWorkerApplication.class, args);
    }
}
