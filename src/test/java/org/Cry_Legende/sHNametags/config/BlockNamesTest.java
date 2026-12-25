package org.Cry_Legende.sHNametags.config;

import org.bukkit.Material;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Liste des blocs au travers desquels on voit : noms, groupes du jeu et étoiles, sans serveur. */
class BlockNamesTest {

    private final List<String> warnings = new ArrayList<>();

    private Set<Material> parse(String... lines) {
        return BlockNames.parse(List.of(lines),
                g -> g.equals("minecraft:impermeable") ? List.of(Material.GLASS, Material.BARRIER) : null, "liste", warnings);
    }

    @Test
    void unGroupeDuJeuDonneTousSesBlocs() {
        assertEquals(Set.of(Material.GLASS, Material.BARRIER), parse("#minecraft:impermeable"));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void uneEtoilePrendToutesLesVitres() {
        Set<Material> panes = parse("*glass_pane");
        assertTrue(panes.containsAll(List.of(Material.GLASS_PANE, Material.WHITE_STAINED_GLASS_PANE)));
        assertFalse(panes.contains(Material.GLASS), "un verre plein n'est pas une vitre");
        assertEquals(17, panes.size(), "la vitre simple et ses 16 couleurs");
    }

    @Test
    void unNomSeulNePrendQueCeBloc() {
        assertEquals(Set.of(Material.ICE), parse("ice"));
        assertEquals(Set.of(Material.ICE), parse(" minecraft:ICE "));
    }

    @Test
    void uneLigneInconnueEstSignaleeEtLesAutresRestent() {
        assertEquals(Set.of(Material.ICE), parse("#minecraft:nexistepas", "verre", "ice"));
        assertEquals(2, warnings.size());
        assertTrue(warnings.getFirst().contains("#minecraft:nexistepas"));
    }

    @Test
    void listeVideAucunBloc() {
        assertTrue(parse().isEmpty());
    }
}
