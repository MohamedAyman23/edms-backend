package com.almanara.edms;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.EnableAspectJAutoProxy;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.retry.annotation.EnableRetry;

@SpringBootApplication
@EnableAsync
@EnableAspectJAutoProxy
@EnableRetry
@EnableScheduling
public class EdmsApplication {
    public static void main(String[] args) {
        SpringApplication.run(EdmsApplication.class, args);
        System.out.println("Almanara EDMS Application started successfully.");
    }
}
