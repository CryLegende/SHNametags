package org.Cry_Legende.sHNametags;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import org.bukkit.Location;

import java.util.function.Predicate;

/** Zones de combat lues dans WorldGuard. Cette classe n'est chargée que si WorldGuard est présent. */
final class Regions {

    private Regions() {
    }

    /** Vrai là où une région autorise explicitement le PvP (drapeau {@code pvp: allow}). Lisible depuis tout fil. */
    static Predicate<Location> pvpAllowed() {
        RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
        return at -> container.createQuery().queryValue(BukkitAdapter.adapt(at), null, Flags.PVP) == StateFlag.State.ALLOW;
    }
}
