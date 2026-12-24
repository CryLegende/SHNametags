package org.Cry_Legende.sHNametags.text;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecentTest {

    private int made;

    private Object make(String key) {
        made++;
        return new Object();
    }

    /** Cent textes servent sans cesse, d'autres défilent : les cent ne sont jamais refaits. */
    @Test
    void unTexteQuiSertNEstJamaisRefait() {
        Recent<String, Object> cache = new Recent<>(150);
        Object[] first = new Object[100];
        for (int i = 0; i < 100; i++) {
            first[i] = cache.get("sert " + i, this::make);
        }
        int before = made;
        int passing = 0;
        for (int round = 0; round < 200; round++) {
            for (int i = 0; i < 100; i++) {
                assertSame(first[i], cache.get("sert " + i, this::make));
            }
            for (int i = 0; i < 20; i++) {
                cache.get("passe " + passing++, this::make);
            }
        }
        assertEquals(before + passing, made, "seuls les textes nouveaux sont faits");
    }

    @Test
    void ceQuiNeSertPlusPart() {
        Recent<String, Object> cache = new Recent<>(10);
        Object old = cache.get("a", this::make);
        for (int i = 0; i < 40; i++) {
            cache.get("b" + i, this::make);
        }
        assertTrue(old != cache.get("a", this::make));
    }
}
