package dev.opencollab.paletter.internal.component;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CodecTest {
    @Test
    void bitsDecodeInTheOrderOfTheirBitsWhateverTheTableOrder() {
        Map<String, Long> table = Map.ofEntries(Map.entry("up", 2L), Map.entry("down", 1L), Map.entry("north", 4L), Map.entry("south", 8L));
        Codec<List<String>> bits = Codec.bits("byte", table);
        assertEquals(List.of("down", "up", "north", "south"), bits.decode((byte) 15));
        assertEquals(List.of("up", "south"), bits.decode((byte) 10));
    }

    @Test
    void aLineComputesAsTheRuleSays() {
        // use_duration: 0.35 seconds is 7 ticks in float arithmetic (6.99999988 in double, which truncates to 6)
        assertEquals(7, Codec.linear("int").times(20).float32().encode(0.35f));
        assertEquals(6, Codec.linear("int").times(20).encode(0.35f));
        // degrees as quarter turns, wrapped into [0, 4)
        Codec<Number> quarterTurns = Codec.linear("int").divide(90).wrap(4);
        assertEquals(3, quarterTurns.encode(-90f));
        assertEquals(1, quarterTurns.encode(450f));
        assertEquals((byte) 5, Codec.linear("byte").times(2).plus(1).encode(2));
    }
}
