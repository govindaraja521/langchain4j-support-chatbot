package com.chatbot;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties
public class SupportChatbotApplication {

    public static void main(String[] args) {
        SpringApplication.run(SupportChatbotApplication.class, args);
    }
}
