package org.Cry_Legende.sHNametags.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Texte d'une ligne en composant : codes {@code &} (couleurs, styles, {@code &#RRGGBB}, {@code &x&R&R&G&G&B&B}) et
 * balises MiniMessage mélangés. Les codes {@code &} passent d'abord en balises MiniMessage (un code couleur remet les
 * styles à zéro, comme dans le jeu), puis le tout est lu par MiniMessage.
 */
public final class Format {

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.builder()
            .character('&')
            .hexCharacter('#')
            .useUnusualXRepeatedCharacterHexFormat()
            .hexColors()
            .build();
    private static final LegacyComponentSerializer HEX = LegacyComponentSerializer.builder()
            .character('&')
            .hexCharacter('#')
            .hexColors()
            .build();
    private static final MiniMessage MINI = MiniMessage.miniMessage();
    /**
     * Textes déjà mis en forme, partagés par tous les pseudos : un composant ne change jamais, et les mêmes textes
     * reviennent sans cesse (images d'un titre animé, phases d'un dégradé, vie). Vidé d'un coup quand il est plein.
     */
    private static final int CACHE_MAX = 2048;
    private static final Map<String, Component> CACHE = new ConcurrentHashMap<>();

    private Format() {
    }

    /** Composant du texte, lu une seule fois pour tous les pseudos qui l'affichent. */
    public static Component parse(String text) {
        Component c = CACHE.get(text);
        if (c != null) {
            return c;
        }
        c = read(text);
        if (CACHE.size() >= CACHE_MAX) {
            CACHE.clear();
        }
        CACHE.put(text, c);
        return c;
    }

    private static Component read(String text) {
        if (text.isEmpty()) {
            return Component.empty();
        }
        String s = text.replace('§', '&');
        if (s.indexOf('&') >= 0) {
            String hex = HEX.serialize(LEGACY.deserialize(s));
            s = MINI.serialize(HEX.deserialize(hex)).replace("\\<", "<").replace("\\", "");
        }
        // Morceaux voisins de même style fusionnés : moins d'octets dans chaque paquet
        return MINI.deserialize(s).compact();
    }

    /** Texte sans mise en forme (lignes vides, debug). */
    public static String plain(Component component) {
        return PlainTextComponentSerializer.plainText().serialize(component);
    }
}
