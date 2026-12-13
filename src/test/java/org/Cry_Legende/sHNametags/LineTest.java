package org.Cry_Legende.sHNametags;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.sHNametags.text.Format;
import org.Cry_Legende.sHNametags.text.Line;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LineTest {

    private static final Map<String, String> STILL = Map.of("%shtitres_titre_anime%", "%shtitres_titre%");

    @Test
    void placeholdersAreCutOut() {
        Line l = Line.compile("&f%player_health_rounded% &4❤ &7(&d#%superior_island_top_level_position%&7)%essentials_afk%", STILL);
        List<Object> parts = l.parts();
        assertEquals(6, parts.size());
        assertEquals(new Line.Token("%player_health_rounded%", "%player_health_rounded%"), parts.get(1));
        assertEquals("%essentials_afk%", ((Line.Token) parts.get(5)).text());
        assertNull(l.still());
    }

    @Test
    void percentWithoutPlaceholderStaysText() {
        Line l = Line.compile("50% de vie", STILL);
        assertEquals(List.of("50% de vie"), l.parts());
    }

    @Test
    void stillVersionReplacesNestedPlaceholderAndPhase() {
        Line l = Line.compile("%changeoutput_equals_input:{shcombat_en_combat}_matcher:oui_ifmatch:&6En combat_else:{shtitres_titre_anime}%", STILL);
        assertNotNull(l.still());
        assertEquals("%changeoutput_equals_input:{shcombat_en_combat}_matcher:oui_ifmatch:&6En combat_else:{shtitres_titre}%",
                ((Line.Token) l.still().parts().getFirst()).text());
        Line g = Line.compile("<gradient:red:dark_red:{phase}>%player_name%</gradient>", STILL);
        assertTrue(g.hasPhase());
        assertEquals("<gradient:red:dark_red:0>", g.still().parts().getFirst());
    }

    @Test
    void phaseRunsFromMinusOneToOne() {
        assertEquals("-1", Line.phase(0, false));
        assertEquals("-0.9", Line.phase(1, false));
        assertEquals("0", Line.phase(10, false));
        assertEquals("0.3", Line.phase(13, false));
        assertEquals("1", Line.phase(20, false));
        assertEquals("-1", Line.phase(21, false));
        assertEquals("1", Line.phase(0, true));
    }

    @Test
    void legacyAndMiniMessageMix() {
        Component c = Format.parse("&c&lADMIN &r<gradient:red:dark_red:0.3>Cry</gradient>");
        assertEquals("ADMIN Cry", Format.plain(c));
        Component admin = c.children().isEmpty() ? c : c.children().getFirst();
        assertEquals(NamedTextColor.RED, admin.color());
        assertTrue(admin.hasDecoration(TextDecoration.BOLD));
        assertEquals("", Format.plain(Format.parse("&7")));
    }

    @Test
    void normalizeDropsColors() {
        assertEquals("yes", Settings.normalize(" &aYes "));
        assertEquals("arene", Settings.normalize("§earene"));
    }
}
