package com.taef.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class TaefServerApplication {

    public static void main(String[] args) {
        SpringApplication.run(TaefServerApplication.class, args);
    }
}
