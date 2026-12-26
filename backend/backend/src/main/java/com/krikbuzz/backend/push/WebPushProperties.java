package com.krikbuzz.backend.push;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "push")
public record WebPushProperties(
        boolean enabled,
        Vapid vapid
) {
    public record Vapid(String publicKey, String privateKey, String subject) {}
}