package org.Cry_Legende.sHNametags;

import com.github.retrooper.packetevents.PacketEvents;
import com.destroystokyo.paper.event.player.PlayerPostRespawnEvent;
import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import org.Cry_Legende.socle.FichierConfig;
import org.Cry_Legende.socle.FichierYaml;
import org.Cry_Legende.socle.Bedrock;
import org.Cry_Legende.socle.Socle;
import org.Cry_Legende.sHNametags.config.Settings;
import org.Cry_Legende.sHNametags.tag.Nametag;
import org.Cry_Legende.sHNametags.tag.PacketListener;
import org.Cry_Legende.sHNametags.tag.Tags;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabExecutor;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPotionEffectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.BiFunction;
import java.util.function.Predicate;

/**
 * Pseudo des joueurs au-dessus de leur tête. Les affichages n'existent que chez les clients (paquets) ; le détail
 * de qui fait quoi et sur quel fil est dans {@link Nametag} et {@link Tags}.
 */
public final class SHNametags extends JavaPlugin implements Listener, TabExecutor {

    private static final String[] CONTENTS = {"groups", "replacements", "refresh.placeholder-intervals",
            "refresh.animation-lod.still-placeholders"};
    private static final List<String> SUBCOMMANDS = List.of("reload", "showown", "simple", "debug");

    private volatile Messages messages;
    private Tags tags;
    private Preferences preferences;
    private PacketListener packets;
    private Papi.Expansion expansion;
    // Null sans WorldGuard : seuls les mondes de combat comptent
    private Predicate<Location> pvpRegion;
    private BukkitTask mainTask;

    @Override
    public void onEnable() {
        Socle.demarrer(this);
        PluginManager pm = getServer().getPluginManager();
        Settings settings;
        try {
            settings = Settings.load(FichierConfig.charger(this, "config.yml", CONTENTS));
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("config.yml illisible, valeurs du jar utilisées jusqu'à la correction puis /shnametags reload : " + reason(e));
            settings = Settings.load(jarYaml("config.yml"));
        }
        settings.warnings.forEach(w -> getLogger().warning("config.yml : " + w));
        try {
            messages = new Messages(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            getLogger().severe("messages.yml illisible, textes du jar utilisés : " + reason(e));
            messages = new Messages(jarYaml("messages.yml"));
        }

        boolean papi = pm.isPluginEnabled("PlaceholderAPI");
        BiFunction<Player, String, String> resolver = papi ? Papi::apply : (p, t) -> t.replace("%player_name%", p.getName());
        tags = new Tags(this, settings, resolver);
        preferences = new Preferences(this);
        packets = new PacketListener(tags);
        PacketEvents.getAPI().getEventManager().registerListener(packets);
        pm.registerEvents(this, this);
        PluginCommand command = getCommand("shnametags");
        if (command != null) {
            command.setExecutor(this);
            command.setTabCompleter(this);
        }
        if (papi) {
            if (pm.isPluginEnabled("WorldGuard")) {
                pvpRegion = Regions.pvpAllowed();
            }
            expansion = new Papi.Expansion(getPluginMeta().getVersion(), p -> {
                Nametag t = tags.get(p.getUniqueId());
                return t == null ? ownByDefault(p) : t.showOwn();
            }, this::inCombatZone);
            expansion.register();
        }
        mainTask = getServer().getScheduler().runTaskTimer(this, tags::mainTick, 1L, 1L);
        for (Player p : getServer().getOnlinePlayers()) {
            tags.join(p, preferences.showOwn(p, ownByDefault(p)));
            tags.simple(p.getUniqueId(), preferences.simple(p));
        }
        getLogger().info(settings.groups.size() + " groupe(s), " + getServer().getOnlinePlayers().size() + " joueur(s) en ligne");
    }

    @Override
    public void onDisable() {
        if (packets != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packets);
        }
        if (mainTask != null) {
            mainTask.cancel();
        }
        if (tags != null) {
            tags.shutdown();
        }
        if (expansion != null) {
            expansion.unregister();
        }
    }

    /** Monde de combat de config.yml, ou région au PvP autorisé. */
    private boolean inCombatZone(Player player) {
        Settings s = tags.settings();
        if (s.combatWorlds.contains(player.getWorld().getName())) {
            return true;
        }
        return s.combatPvpRegions && pvpRegion != null && pvpRegion.test(player.getLocation());
    }

    private static YamlConfiguration jarYaml(String name) {
        YamlConfiguration y = new YamlConfiguration();
        try {
            y.loadFromString(FichierYaml.duJar(name));
        } catch (IOException | InvalidConfigurationException ignored) {
            // fichier du jar toujours valide
        }
        return y;
    }

    /** Ce qui ne va pas dans un fichier, ligne comprise, sans son nom (donné à part). */
    private static String reason(Exception e) {
        return (e instanceof InvalidConfigurationException && e.getCause() != null ? e.getCause() : e).getMessage();
    }

    // ------------------------------------------------------------------------------------------ évènements

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        tags.join(p, preferences.showOwn(p, ownByDefault(p)));
        tags.simple(p.getUniqueId(), preferences.simple(p));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        tags.quit(event.getPlayer().getUniqueId());
    }

    /** Fin du tick : les mises à jour du fil principal partent, un envoi par joueur qui regarde. */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        tags.tickEnd();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDeath(PlayerDeathEvent event) {
        Nametag t = tags.get(event.getPlayer().getUniqueId());
        if (t != null) {
            t.hiddenNow(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerPostRespawnEvent event) {
        Nametag t = tags.get(event.getPlayer().getUniqueId());
        if (t != null) {
            tags.respawned(t);
            t.recheckSoon();
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEffect(EntityPotionEffectEvent event) {
        if (event.getEntity() instanceof Player p) {
            recheck(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent event) {
        recheck(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent event) {
        recheck(event.getPlayer());
    }

    /** L'état change au tick suivant (l'évènement arrive avant le changement) : un passage complet à ce moment-là. */
    private void recheck(Player p) {
        Nametag t = tags.get(p.getUniqueId());
        if (t != null) {
            t.recheckSoon();
        }
    }

    // --------------------------------------------------------------------------------------------- commande

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
        if (!SUBCOMMANDS.contains(sub)) {
            List<String> allowed = allowed(sender);
            if (allowed.isEmpty()) {
                messages.send(sender, "no-permission");
            } else {
                messages.send(sender, "usage", "sous-commandes", String.join("|", allowed));
            }
            return true;
        }
        if (!sender.hasPermission("shnametags.admin." + sub)) {
            messages.send(sender, "no-permission");
            return true;
        }
        switch (sub) {
            case "reload" -> reload(sender);
            case "showown" -> showOwn(sender, args);
            case "simple" -> simple(sender, args);
            default -> debug(sender, args);
        }
        return true;
    }

    private List<String> allowed(CommandSender sender) {
        List<String> out = new ArrayList<>();
        for (String s : SUBCOMMANDS) {
            if (sender.hasPermission("shnametags.admin." + s)) {
                out.add(s);
            }
        }
        return out;
    }

    private void reload(CommandSender sender) {
        Settings settings;
        Messages texts;
        String file = "config.yml";
        try {
            settings = Settings.load(FichierConfig.charger(this, "config.yml", CONTENTS));
            file = "messages.yml";
            texts = new Messages(FichierConfig.charger(this, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            messages.send(sender, "reload-failed", "fichier", file, "erreur", reason(e));
            return;
        }
        settings.warnings.forEach(w -> getLogger().warning("config.yml : " + w));
        messages = texts;
        tags.apply(settings);
        messages.send(sender, "reload-done", "groupes", String.valueOf(settings.groups.size()));
    }

    /** Voit-il son propre pseudo tant qu'il n'a rien choisi ? */
    private boolean ownByDefault(Player player) {
        return Bedrock.est(player) ? tags.settings().showOwnBedrock : tags.settings().showOwnDefault;
    }

    private void showOwn(CommandSender sender, String[] args) {
        boolean console = !(sender instanceof Player);
        if (args.length < 3 || !(args[2].equalsIgnoreCase("true") || args[2].equalsIgnoreCase("false"))) {
            if (!console) {
                messages.send(sender, "showown-usage");
            }
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        Nametag t = target == null ? null : tags.get(target.getUniqueId());
        if (t == null) {
            if (!console) {
                messages.send(sender, "player-not-found", "joueur", args[1]);
            }
            return;
        }
        boolean value = Boolean.parseBoolean(args[2]);
        preferences.set(target, value);
        t.showOwn(value);
        if (!console) {
            messages.send(sender, "showown-done", "joueur", target.getName(), "valeur", String.valueOf(value));
        }
    }

    /** /shnametags simple &lt;on|off&gt; &lt;joueur&gt; : pseudos simples pour lui, gardé sur lui ; rien ne lui est écrit. */
    private void simple(CommandSender sender, String[] args) {
        String state = args.length < 3 ? "" : args[1].toLowerCase(Locale.ROOT);
        if (!state.equals("on") && !state.equals("off")) {
            messages.send(sender, "simple-usage");
            return;
        }
        Player target = Bukkit.getPlayerExact(args[2]);
        if (target == null) {
            messages.send(sender, "player-not-found", "joueur", args[2]);
            return;
        }
        preferences.simple(target, state.equals("on"));
        tags.simple(target.getUniqueId(), state.equals("on"));
        if (sender instanceof Player) {
            messages.send(sender, "simple-" + state, "joueur", target.getName());
        }
    }

    private void debug(CommandSender sender, String[] args) {
        Tags.Stats.Window w = tags.stats().take();
        double seconds = Math.max(0.05, w.seconds());
        messages.send(sender, "debug-stats", "secondes", String.format(Locale.ROOT, "%.0f", w.seconds()),
                "passage", String.format(Locale.ROOT, "%.1f", w.refreshMicros()), "passages", String.valueOf(w.refreshes()),
                "rayon", String.format(Locale.ROOT, "%.1f", w.rayMicros()), "rayons", String.valueOf(w.rays()),
                "paquets", String.format(Locale.ROOT, "%.1f", w.packets() / seconds),
                "octets", String.format(Locale.ROOT, "%.1f", w.bytes() / seconds / 1024), "retenus", String.valueOf(w.held()));
        if (args.length < 2) {
            return;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        Nametag t = target == null ? null : tags.get(target.getUniqueId());
        if (t == null) {
            messages.send(sender, "player-not-found", "joueur", args[1]);
            return;
        }
        Nametag.Debug d = t.debug();
        messages.send(sender, "debug-head", "joueur", target.getName(), "groupe", d.group(),
                "etat", messages.text(d.hidden() ? "debug-hidden" : "debug-shown"), "accroupi", String.valueOf(d.shift()),
                "taille", String.format(Locale.ROOT, "%.2f", d.scale()), "showown", String.valueOf(d.showOwn()),
                "passage", String.valueOf(d.ticksSinceRefresh()), "fil", d.thread());
        messages.send(sender, "debug-lines", "lignes", d.lines(),
                "octets", d.extraBytes() > 0 ? d.mainBytes() + " + " + d.extraBytes() : String.valueOf(d.mainBytes()));
        List<String> names = new ArrayList<>();
        for (Nametag.Debug.Seen v : d.viewers()) {
            names.add(messages.text("debug-viewer", "joueur", v.name(),
                    "details", (v.far() ? messages.text("debug-far") : "") + (v.obscured() ? messages.text("debug-obscured") : "")
                            + (v.simple() ? messages.text("debug-simple") : "")));
        }
        messages.send(sender, "debug-viewers", "nombre", String.valueOf(names.size()),
                "joueurs", names.isEmpty() ? messages.text("debug-none") : String.join("&7, ", names));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        List<String> out = new ArrayList<>();
        if (args.length == 1) {
            for (String s : allowed(sender)) {
                if (s.startsWith(args[0].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 2 && (args[0].equalsIgnoreCase("showown") || args[0].equalsIgnoreCase("debug"))
                && sender.hasPermission("shnametags.admin." + args[0].toLowerCase(Locale.ROOT))) {
            for (Player p : getServer().getOnlinePlayers()) {
                if (p.getName().toLowerCase(Locale.ROOT).startsWith(args[1].toLowerCase(Locale.ROOT))) {
                    out.add(p.getName());
                }
            }
        } else if (args[0].equalsIgnoreCase("simple") && args.length <= 3 && sender.hasPermission("shnametags.admin.simple")) {
            List<String> choices = args.length == 2 ? List.of("on", "off") : getServer().getOnlinePlayers().stream().map(Player::getName).toList();
            for (String s : choices) {
                if (s.toLowerCase(Locale.ROOT).startsWith(args[args.length - 1].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        } else if (args.length == 3 && args[0].equalsIgnoreCase("showown") && sender.hasPermission("shnametags.admin.showown")) {
            for (String s : List.of("true", "false")) {
                if (s.startsWith(args[2].toLowerCase(Locale.ROOT))) {
                    out.add(s);
                }
            }
        }
        return out;
    }
}
