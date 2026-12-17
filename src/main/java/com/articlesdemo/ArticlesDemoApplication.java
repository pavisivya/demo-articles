package com.articlesdemo;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ArticlesDemoApplication {

    public static void main(String[] args) {
        SpringApplication.run(ArticlesDemoApplication.class, args);
    }
}
