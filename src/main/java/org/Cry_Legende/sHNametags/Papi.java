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

    /** {@code %shnametags_showown%} : true si le joueur voit son propre pseudo. */
    static final class Expansion extends PlaceholderExpansion {

        private final String version;
        private final Predicate<Player> showOwn;

        Expansion(String version, Predicate<Player> showOwn) {
            this.version = version;
            this.showOwn = showOwn;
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
            if (!"showown".equalsIgnoreCase(params)) {
                return null;
            }
            Player online = player == null ? null : player.getPlayer();
            return online == null ? "" : String.valueOf(showOwn.test(online));
        }
    }
}
