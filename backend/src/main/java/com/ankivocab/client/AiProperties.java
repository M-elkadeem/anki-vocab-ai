package com.ankivocab.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under app.ai. */
@ConfigurationProperties("app.ai")
public record AiProperties(String url, Duration connectTimeout, Duration readTimeout) {
}
