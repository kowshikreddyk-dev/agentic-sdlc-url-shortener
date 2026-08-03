package com.kowshik.agentic.shortener;

import com.kowshik.agentic.shortener.service.Base62;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class Base62Test {

    @Test
    void roundTripsRepresentativeValues() {
        for (long v : new long[]{0, 1, 61, 62, 916_132_832L, Long.MAX_VALUE}) {
            assertEquals(v, Base62.decode(Base62.encode(v)), "round trip failed for " + v);
        }
    }

    @Test
    void encodesKnownValues() {
        assertEquals("0", Base62.encode(0));
        assertEquals("z", Base62.encode(35));
        assertEquals("10", Base62.encode(62));
    }

    @Test
    void rejectsNegativeAndInvalidInput() {
        assertThrows(IllegalArgumentException.class, () -> Base62.encode(-1));
        assertThrows(IllegalArgumentException.class, () -> Base62.decode("abc!"));
        assertThrows(IllegalArgumentException.class, () -> Base62.decode(""));
    }
}
