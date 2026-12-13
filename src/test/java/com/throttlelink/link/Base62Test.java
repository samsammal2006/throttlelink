package com.throttlelink.link;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Random;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class Base62Test {

    @Test
    @DisplayName("encodes known values")
    void knownValues() {
        assertEquals("0", Base62.encode(0));
        assertEquals("1", Base62.encode(1));
        assertEquals("9", Base62.encode(9));
        assertEquals("A", Base62.encode(10));
        assertEquals("Z", Base62.encode(35));
        assertEquals("a", Base62.encode(36));
        assertEquals("z", Base62.encode(61));
        assertEquals("10", Base62.encode(62));
        assertEquals("100", Base62.encode(62L * 62L));
    }

    @Test
    @DisplayName("decode is the inverse of encode")
    void roundTrip() {
        long[] values = {0, 1, 61, 62, 63, 3843, 3844, 123_456_789L, Integer.MAX_VALUE, Long.MAX_VALUE};
        for (long v : values) {
            assertEquals(v, Base62.decode(Base62.encode(v)), "value " + v);
        }
        Random random = new Random(42);
        for (int i = 0; i < 10_000; i++) {
            long v = random.nextLong() & Long.MAX_VALUE;
            assertEquals(v, Base62.decode(Base62.encode(v)));
        }
    }

    @Test
    @DisplayName("rejects invalid input")
    void invalidInput() {
        assertThrows(IllegalArgumentException.class, () -> Base62.encode(-1));
        assertThrows(IllegalArgumentException.class, () -> Base62.decode(""));
        assertThrows(IllegalArgumentException.class, () -> Base62.decode(null));
        assertThrows(IllegalArgumentException.class, () -> Base62.decode("ab-c"));
        assertThrows(IllegalArgumentException.class, () -> Base62.decode("zzzzzzzzzzzzzzzz")); // overflows a long
        assertThrows(IllegalArgumentException.class, () -> Base62.random(0, new Random()));
    }

    @Test
    @DisplayName("random codes have the requested length and only base62 characters")
    void randomCodes() {
        Random random = new Random(7);
        for (int length = 1; length <= 32; length++) {
            String code = Base62.random(length, random);
            assertEquals(length, code.length());
            for (char c : code.toCharArray()) {
                assertTrue(Base62.ALPHABET.indexOf(c) >= 0, "unexpected character " + c);
            }
        }
    }

    @Test
    @DisplayName("random codes use the whole alphabet")
    void randomCodesCoverAlphabet() {
        Random random = new Random(1);
        boolean[] seen = new boolean[62];
        for (int i = 0; i < 2000; i++) {
            for (char c : Base62.random(7, random).toCharArray()) {
                seen[Base62.ALPHABET.indexOf(c)] = true;
            }
        }
        for (int i = 0; i < seen.length; i++) {
            assertTrue(seen[i], "character never produced: " + Base62.ALPHABET.charAt(i));
        }
    }
}
