package com.throttlelink.link;

import java.util.Random;

/** Base62 helpers (digits, upper-case, lower-case): number encoding and random code generation. */
public final class Base62 {

    public static final String ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz";
    private static final int BASE = ALPHABET.length();

    private Base62() {
    }

    /** Encodes a non-negative number, most significant digit first. {@code encode(0)} is {@code "0"}. */
    public static String encode(long value) {
        if (value < 0) {
            throw new IllegalArgumentException("value must be >= 0");
        }
        if (value == 0) {
            return "0";
        }
        StringBuilder sb = new StringBuilder();
        long v = value;
        while (v > 0) {
            sb.append(ALPHABET.charAt((int) (v % BASE)));
            v /= BASE;
        }
        return sb.reverse().toString();
    }

    /** Inverse of {@link #encode(long)}. Throws {@link IllegalArgumentException} for characters outside the alphabet. */
    public static long decode(String text) {
        if (text == null || text.isEmpty()) {
            throw new IllegalArgumentException("text must not be empty");
        }
        long result = 0;
        for (int i = 0; i < text.length(); i++) {
            int digit = ALPHABET.indexOf(text.charAt(i));
            if (digit < 0) {
                throw new IllegalArgumentException("Not a base62 character: '" + text.charAt(i) + "'");
            }
            try {
                result = Math.addExact(Math.multiplyExact(result, (long) BASE), digit);
            } catch (ArithmeticException e) {
                throw new IllegalArgumentException("Value does not fit in a long: " + text);
            }
        }
        return result;
    }

    /** Random code of exactly {@code length} base62 characters. Pass a {@code SecureRandom} for unguessable codes. */
    public static String random(int length, Random random) {
        if (length < 1) {
            throw new IllegalArgumentException("length must be >= 1");
        }
        char[] out = new char[length];
        for (int i = 0; i < length; i++) {
            out[i] = ALPHABET.charAt(random.nextInt(BASE));
        }
        return new String(out);
    }
}
