package com.ankivocab.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Settings under app.generation. The number of workers is also the limit for parallel AI calls. */
@ConfigurationProperties("app.generation")
public record GenerationProperties(boolean enabled, int workers) {
}
