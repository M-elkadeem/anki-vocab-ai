package com.ankivocab.client;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under app.anki. */
@ConfigurationProperties("app.anki")
public record AnkiProperties(String url, String noteType, Duration connectTimeout, Duration readTimeout) {
}
