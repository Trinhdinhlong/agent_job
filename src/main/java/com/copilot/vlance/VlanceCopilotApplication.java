package com.copilot.vlance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
@ConfigurationPropertiesScan
public class VlanceCopilotApplication {

    public static void main(String[] args) {
        SpringApplication.run(VlanceCopilotApplication.class, args);
    }
}
