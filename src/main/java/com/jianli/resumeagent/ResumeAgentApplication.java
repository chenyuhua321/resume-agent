package com.jianli.resumeagent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ResumeAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(ResumeAgentApplication.class, args);
    }
}
