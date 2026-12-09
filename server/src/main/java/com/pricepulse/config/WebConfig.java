package com.pricepulse.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.lang.NonNull;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Spring Boot only serves index.html automatically for the site root "/". This makes the
 * Sample Store's folder address work too: /sample-store and /sample-store/ show /sample-store/index.html.
 */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    @Override
    public void addViewControllers(@NonNull ViewControllerRegistry registry) {
        registry.addRedirectViewController("/sample-store", "/sample-store/");
        registry.addRedirectViewController("/sample-store/zaydan", "/sample-store/zaydan/");
        registry.addViewController("/sample-store/").setViewName("forward:/sample-store/index.html");
    }
}
