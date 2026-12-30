package org.Cry_Legende.sHNametags;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Choix « voir son propre pseudo » de chaque joueur, gardé sur le joueur (données persistantes, clé
 * {@code shnametags:show_own}). Choix plus anciens repris une fois, à la connexion du joueur : la clé
 * {@code unlimitednametags:pref_show_own_self}, puis la liste {@code reprise/show-own-false.txt} (un UUID par ligne :
 * ces joueurs ne voient pas leur pseudo).
 */
final class Preferences {

    private static final NamespacedKey OLD_KEY = new NamespacedKey("unlimitednametags", "pref_show_own_self");

    private final Plugin plugin;
    private final NamespacedKey key;
    private final NamespacedKey simpleKey;
    private final Path list;
    private final Logger log;
    private final Set<UUID> pending = ConcurrentHashMap.newKeySet();

    Preferences(Plugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "show_own");
        this.simpleKey = new NamespacedKey(plugin, "simple");
        this.list = plugin.getDataFolder().toPath().resolve("reprise").resolve("show-own-false.txt");
        this.log = plugin.getLogger();
        if (Files.isRegularFile(list)) {
            try {
                for (String line : Files.readAllLines(list, StandardCharsets.UTF_8)) {
                    String t = line.trim();
                    if (!t.isEmpty() && !t.startsWith("#")) {
                        try {
                            pending.add(UUID.fromString(t));
                        } catch (IllegalArgumentException ignored) {
                            // ligne qui n'est pas un UUID
                        }
                    }
                }
                log.info("reprise/show-own-false.txt : " + pending.size() + " joueur(s) à reprendre à leur connexion");
            } catch (IOException e) {
                log.warning("reprise/show-own-false.txt illisible : " + e.getMessage());
            }
        }
    }

    /** Choix du joueur (fil du joueur, à sa connexion) ; une ancienne valeur est reprise une fois. */
    boolean showOwn(Player player, boolean fallback) {
        PersistentDataContainer pdc = player.getPersistentDataContainer();
        Boolean own = pdc.get(key, PersistentDataType.BOOLEAN);
        Boolean old = pdc.has(OLD_KEY) ? pdc.get(OLD_KEY, PersistentDataType.BOOLEAN) : null;
        if (old != null) {
            pdc.remove(OLD_KEY);
            if (own == null) {
                own = old;
                pdc.set(key, PersistentDataType.BOOLEAN, own);
            }
        }
        if (pending.remove(player.getUniqueId())) {
            if (own == null) {
                own = false;
                pdc.set(key, PersistentDataType.BOOLEAN, false);
            }
            // Le choix est déjà sur le joueur : si l'écriture se perd, il sera seulement repris une deuxième fois
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, this::save);
        }
        return own == null ? fallback : own;
    }

    /** Pseudos simples : gardé sur le joueur, absent = pseudos complets. */
    boolean simple(Player player) {
        return player.getPersistentDataContainer().has(simpleKey);
    }

    void simple(Player player, boolean simple) {
        if (simple) {
            player.getPersistentDataContainer().set(simpleKey, PersistentDataType.BOOLEAN, true);
        } else {
            player.getPersistentDataContainer().remove(simpleKey);
        }
    }

    void set(Player player, boolean show) {
        player.getPersistentDataContainer().set(key, PersistentDataType.BOOLEAN, show);
    }

    /** Réécrit la liste de reprise (supprimée une fois vide). */
    private synchronized void save() {
        try {
            if (pending.isEmpty()) {
                Files.deleteIfExists(list);
                log.info("reprise/show-own-false.txt : tout est repris, fichier supprimé");
                return;
            }
            StringBuilder b = new StringBuilder();
            for (UUID id : pending) {
                b.append(id).append('\n');
            }
            Files.writeString(list, b.toString(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log.warning("reprise/show-own-false.txt : écriture impossible : " + e.getMessage());
        }
    }
}
