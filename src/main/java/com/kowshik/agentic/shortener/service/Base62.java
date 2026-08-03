package com.kowshik.agentic.shortener.service;

/**
 * Base62 codec for compact, URL-safe short codes. Sequence-ID based encoding gives
 * collision-free codes by construction (unlike random generation, no retry loop needed).
 */
public final class Base62 {

    static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private static final int BASE = ALPHABET.length();

    private Base62() {}

    public static String encode(long value) {
        if (value < 0) throw new IllegalArgumentException("value must be non-negative");
        if (value == 0) return "0";
        StringBuilder sb = new StringBuilder();
        while (value > 0) {
            sb.append(ALPHABET.charAt((int) (value % BASE)));
            value /= BASE;
        }
        return sb.reverse().toString();
    }

    public static long decode(String s) {
        if (s == null || s.isEmpty()) throw new IllegalArgumentException("empty input");
        long v = 0;
        for (char c : s.toCharArray()) {
            int idx = ALPHABET.indexOf(c);
            if (idx < 0) throw new IllegalArgumentException("invalid base62 character: " + c);
            v = v * BASE + idx;
        }
        return v;
    }
}
