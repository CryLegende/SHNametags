package org.Cry_Legende.sHNametags.config;

import org.bukkit.Material;

import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Liste de blocs écrite dans {@code config.yml} : un bloc ({@code slime_block}), un groupe du jeu ({@code
 * #minecraft:impermeable}) ou un nom avec une étoile ({@code *glass_pane}). Les groupes et les étoiles prennent tout seuls
 * les blocs des prochaines versions. Une ligne inconnue est signalée puis ignorée.
 */
final class BlockNames {

    private static final String NAMESPACE = "minecraft:";

    private BlockNames() {
    }

    /** {@code groups} rend les blocs d'un groupe du jeu, {@code null} s'il n'existe pas. */
    static Set<Material> parse(List<String> lines, Function<String, Collection<Material>> groups, String option,
                               List<String> warnings) {
        Set<Material> out = EnumSet.noneOf(Material.class);
        for (String line : lines) {
            String name = line.strip().toLowerCase(Locale.ROOT);
            Collection<Material> found = name.startsWith("#") ? groups.apply(name.substring(1)) : named(name);
            if (found == null || found.isEmpty()) {
                warnings.add(option + " : « " + line + " » inconnu (bloc, groupe #minecraft:… ou nom avec *), ignoré");
            } else {
                out.addAll(found);
            }
        }
        return out;
    }

    /** Blocs de ce nom ; une étoile remplace n'importe quel morceau. */
    private static Collection<Material> named(String name) {
        String key = name.startsWith(NAMESPACE) ? name.substring(NAMESPACE.length()) : name;
        Pattern pattern = Pattern.compile(Pattern.quote(key).replace("*", "\\E.*\\Q"));
        List<Material> found = new ArrayList<>();
        for (Material m : Material.values()) {
            if (!m.isLegacy() && pattern.matcher(m.getKey().getKey()).matches()) {
                found.add(m);
            }
        }
        return found;
    }
}
