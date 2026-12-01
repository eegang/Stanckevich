package ru.sfu.stankevich;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class StankevichApplication {

    public static void main(String[] args) {
        SpringApplication.run(StankevichApplication.class, args);
    }
}
