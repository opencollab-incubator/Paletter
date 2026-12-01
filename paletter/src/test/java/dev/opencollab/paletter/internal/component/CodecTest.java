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
}
