package com.throttlelink.link;

import java.security.SecureRandom;

import org.springframework.stereotype.Component;

/** Default generator: random base62 characters from a {@link SecureRandom}, so codes cannot be enumerated or predicted. */
@Component
public class SecureCodeGenerator implements CodeGenerator {

    private final SecureRandom random = new SecureRandom();

    @Override
    public String next(int length) {
        return Base62.random(length, random);
    }
}
