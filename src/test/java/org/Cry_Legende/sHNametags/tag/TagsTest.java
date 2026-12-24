package org.Cry_Legende.sHNametags.tag;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tour des murs (rayons par tick) et hauteur du pseudo chez les anciens clients, sans serveur. */
class TagsTest {

    /** Un pseudo vu par tous les autres : un rayon par paire que l'autre joueur n'a pas déjà lancé depuis son dernier tour. */
    private static final class Crowd {
        final int players;
        final int interval;
        final int budget;
        final long[] due;
        final long[] seen;
        final Map<Long, Long> rays = new HashMap<>();
        int mostRays;
        long longestWait;

        Crowd(int players, int interval, int budget) {
            this.players = players;
            this.interval = interval;
            this.budget = budget;
            this.due = new long[players];
            this.seen = new long[players];
            java.util.Arrays.fill(seen, -1);
        }

        void tick(long now) {
            List<Integer> turn = new ArrayList<>();
            for (int i = 0; i < players; i++) {
                if (now >= due[i]) {
                    turn.add(i);
                }
            }
            int cast = Tags.turns(turn, i -> due[i], budget, i -> look(i, now));
            mostRays = Math.max(mostRays, cast);
        }

        private int look(int me, long now) {
            long before = seen[me];
            if (before >= 0) {
                longestWait = Math.max(longestWait, now - before);
            }
            seen[me] = now;
            due[me] = Tags.nextWalls(now, me, interval);
            int cast = 0;
            for (int other = 0; other < players; other++) {
                if (other == me) {
                    continue;
                }
                long pair = (long) Math.min(me, other) << 32 | Math.max(me, other);
                Long known = rays.get(pair);
                if (known == null || known <= before) {
                    rays.put(pair, now);
                    cast++;
                }
            }
            return cast;
        }
    }

    @Test
    void unPetitGroupeEstRegardeAChaqueIntervalle() {
        Crowd crowd = new Crowd(20, 5, 1000);
        long all = 0;
        for (long t = 1; t <= 505; t++) {
            Map<Long, Long> before = new HashMap<>(crowd.rays);
            crowd.tick(t);
            if (t > 5) {
                all += crowd.rays.entrySet().stream().filter(e -> !e.getValue().equals(before.get(e.getKey()))).count();
            }
        }
        assertEquals(5, crowd.longestWait, "jamais plus tard que l'intervalle");
        assertEquals(20 * 19 / 2 * 100, all, "un rayon par paire et par intervalle, pour les deux sens");
    }

    @Test
    void uneFouleSePartageLesRayonsEtPersonneNEstOublie() {
        Crowd crowd = new Crowd(200, 5, 1000);
        for (long t = 1; t <= 2000; t++) {
            crowd.tick(t);
        }
        assertTrue(crowd.mostRays < 1000 + 200, "au plus le plafond, à un joueur près : " + crowd.mostRays);
        assertTrue(crowd.longestWait <= 45, "chacun repasse : " + crowd.longestWait + " ticks au plus long");
        for (int i = 0; i < 200; i++) {
            assertTrue(crowd.seen[i] > 2000 - 45, "joueur " + i + " regardé pour la dernière fois au tick " + crowd.seen[i]);
        }
    }

    @Test
    void lesToursSontEtales() {
        assertEquals(15, Tags.nextWalls(10, 0, 5));
        assertEquals(12, Tags.nextWalls(10, 3, 5), "en retard sur son tick : il le retrouve");
        assertEquals(17, Tags.nextWalls(12, 3, 5));
        assertEquals(8, Tags.nextWalls(7, 4, 1));
    }

    @Test
    void lePseudoEstReleveChezLesAnciensClients() {
        assertEquals(0.45f, Tags.seat(762), "1.19.4");
        assertEquals(0.45f, Tags.seat(763), "1.20.1");
        assertEquals(0f, Tags.seat(764), "1.20.2");
        assertEquals(0f, Tags.seat(778));
        assertEquals(0f, Tags.seat(0), "version inconnue : comme un client récent");
    }
}
