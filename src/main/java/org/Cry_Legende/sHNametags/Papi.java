package org.Cry_Legende.sHNametags;

import me.clip.placeholderapi.PlaceholderAPI;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.util.function.Predicate;

/** Tout ce qui touche à PlaceholderAPI (classe chargée seulement s'il est là). */
final class Papi {

    private Papi() {
    }

    static String apply(Player player, String text) {
        return PlaceholderAPI.setPlaceholders(player, text);
    }

    /**
     * {@code %shnametags_showown%} : true si le joueur voit son propre pseudo. {@code %shnametags_zone_combat%} : oui si le
     * joueur est dans un monde de combat ou dans une région où le PvP est autorisé (config.yml, {@code combat}).
     */
    static final class Expansion extends PlaceholderExpansion {

        private final String version;
        private final Predicate<Player> showOwn;
        private final Predicate<Player> fighting;

        Expansion(String version, Predicate<Player> showOwn, Predicate<Player> fighting) {
            this.version = version;
            this.showOwn = showOwn;
            this.fighting = fighting;
        }

        @Override
        public String getIdentifier() {
            return "shnametags";
        }

        @Override
        public String getAuthor() {
            return "Cry_Legende";
        }

        @Override
        public String getVersion() {
            return version;
        }

        @Override
        public boolean persist() {
            return true;
        }

        @Override
        public String onRequest(OfflinePlayer player, String params) {
            Player online = player == null ? null : player.getPlayer();
            if ("zone_combat".equalsIgnoreCase(params)) {
                return online == null ? "" : fighting.test(online) ? "oui" : "non";
            }
            if (!"showown".equalsIgnoreCase(params)) {
                return null;
            }
            return online == null ? "" : String.valueOf(showOwn.test(online));
        }
    }
}
