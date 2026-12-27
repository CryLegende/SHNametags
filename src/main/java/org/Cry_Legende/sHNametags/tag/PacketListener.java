package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerInput;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerCamera;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerJoinGame;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerRespawn;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes;
import org.Cry_Legende.socle.Porteur;

import java.util.Arrays;
import java.util.UUID;

/**
 * Suit ce que chaque client a du porteur, d'après les paquets qui partent vers lui (fil réseau du joueur) :
 * <ul>
 *   <li>apparition du porteur : le pseudo est envoyé et monté juste derrière, dans le même lot, et le porteur apparaît là où il
 *   est vraiment ({@link Porteur}) ;</li>
 *   <li>destruction du porteur : ses affichages sont ajoutés au même paquet (aucun ne peut rester seul) ;</li>
 *   <li>liste des passagers du porteur : nos affichages y sont remis à la fin (un autre plugin qui y met les siens, un
 *   joueur assis sur la tête), la liste sans eux est gardée pour nos propres envois ;</li>
 *   <li>réapparition (même annulée par le changement de monde sans écran de chargement), caméra, attribut de taille,
 *   touche d'accroupissement.</li>
 * </ul>
 * Priorité haute : les plugins qui complètent la liste des passagers passent avant.
 */
public final class PacketListener extends PacketListenerAbstract {

    private final Tags tags;

    public PacketListener(Tags tags) {
        super(PacketListenerPriority.HIGH);
        this.tags = tags;
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        PacketTypeCommon type = event.getPacketType();
        if (type != PacketType.Play.Server.SPAWN_ENTITY && type != PacketType.Play.Server.DESTROY_ENTITIES
                && type != PacketType.Play.Server.SET_PASSENGERS && type != PacketType.Play.Server.RESPAWN
                && type != PacketType.Play.Server.JOIN_GAME && type != PacketType.Play.Server.UPDATE_ATTRIBUTES
                && type != PacketType.Play.Server.CAMERA) {
            return;
        }
        User user = event.getUser();
        UUID viewer = user == null ? null : user.getUUID();
        // Une réapparition annulée compte quand même : le changement de monde sans écran de chargement la remplace par le
        // retrait de toutes les entités du client, son propre pseudo compris
        if (viewer == null || (event.isCancelled() && type != PacketType.Play.Server.RESPAWN)) {
            return;
        }
        if (type == PacketType.Play.Server.SPAWN_ENTITY) {
            WrapperPlayServerSpawnEntity p = new WrapperPlayServerSpawnEntity(event);
            Nametag tag = tags.byEntity(p.getEntityId());
            if (tag != null && !tag.ownerId.equals(viewer)) {
                Porteur.placer(event, p, tag.player.getLocation());
                event.getTasksAfterSend().add(() -> tags.spawned(tag, viewer, user));
            }
        } else if (type == PacketType.Play.Server.DESTROY_ENTITIES) {
            destroyed(event, viewer);
        } else if (type == PacketType.Play.Server.SET_PASSENGERS) {
            passengers(event, viewer);
        } else if (type == PacketType.Play.Server.RESPAWN) {
            // Annulée : le client garde son monde (null : celui qu'on lui connaît ne change pas), mais plus rien dedans
            String world = event.isCancelled() ? null : new WrapperPlayServerRespawn(event).getWorldName().orElse(null);
            Nametag self = tags.get(viewer);
            event.getTasksAfterSend().add(() -> {
                tags.clientWorld(viewer, world);
                if (self != null) {
                    tags.selfRespawned(self);
                }
            });
        } else if (type == PacketType.Play.Server.JOIN_GAME) {
            WrapperPlayServerJoinGame p = new WrapperPlayServerJoinGame(event);
            String world = p.getWorldName();
            event.getTasksAfterSend().add(() -> tags.clientWorld(viewer, world));
        } else if (type == PacketType.Play.Server.UPDATE_ATTRIBUTES) {
            Nametag self = tags.get(viewer);
            if (self == null) {
                return;
            }
            WrapperPlayServerUpdateAttributes p = new WrapperPlayServerUpdateAttributes(event);
            if (p.getEntityId() != self.entityId) {
                return;
            }
            for (WrapperPlayServerUpdateAttributes.Property property : p.getProperties()) {
                if (property.getAttribute() == Attributes.SCALE) {
                    float value = (float) Math.max(0.0625, Math.min(16, property.calcValue()));
                    event.getTasksAfterSend().add(() -> self.scale(value));
                    break;
                }
            }
        } else {
            Nametag self = tags.get(viewer);
            if (self != null) {
                WrapperPlayServerCamera p = new WrapperPlayServerCamera(event);
                boolean own = p.getCameraId() == self.entityId;
                event.getTasksAfterSend().add(() -> self.camera(own));
            }
        }
    }

    private void destroyed(PacketSendEvent event, UUID viewer) {
        WrapperPlayServerDestroyEntities p = new WrapperPlayServerDestroyEntities(event);
        int[] ids = p.getEntityIds();
        int[] extra = null;
        int n = 0;
        for (int id : ids) {
            Nametag tag = tags.byEntity(id);
            if (tag == null || tag.ownerId.equals(viewer)) {
                continue;
            }
            tags.lost(tag, viewer);
            int[] ours = tag.ids();
            if (extra == null) {
                extra = new int[ids.length * 2];
            } else if (n + ours.length > extra.length) {
                extra = Arrays.copyOf(extra, extra.length * 2 + ours.length);
            }
            for (int d : ours) {
                extra[n++] = d;
            }
        }
        if (n > 0) {
            int[] all = Arrays.copyOf(ids, ids.length + n);
            System.arraycopy(extra, 0, all, ids.length, n);
            p.setEntityIds(all);
            event.markForReEncode(true);
        }
    }

    private void passengers(PacketSendEvent event, UUID viewer) {
        WrapperPlayServerSetPassengers p = new WrapperPlayServerSetPassengers(event);
        Nametag tag = tags.byEntity(p.getEntityId());
        if (tag == null) {
            return;
        }
        int[] list = p.getPassengers();
        int[] base = without(without(list, tag.displayId), tag.extraId);
        int[] mounted;
        synchronized (tag) {
            Viewer v = tag.viewers.get(viewer);
            if (v != null) {
                v.base = base;
            }
            mounted = v == null ? Viewer.NONE : tag.spawned(v);
        }
        int[] wanted = base;
        if (mounted.length > 0) {
            wanted = Arrays.copyOf(base, base.length + mounted.length);
            System.arraycopy(mounted, 0, wanted, base.length, mounted.length);
        }
        if (!Arrays.equals(wanted, list)) {
            p.setPassengers(wanted);
            event.markForReEncode(true);
        }
    }

    private static int[] without(int[] list, int id) {
        int count = 0;
        for (int x : list) {
            if (x == id) {
                count++;
            }
        }
        if (count == 0) {
            return list;
        }
        int[] out = new int[list.length - count];
        int i = 0;
        for (int x : list) {
            if (x != id) {
                out[i++] = x;
            }
        }
        return out;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.PLAYER_INPUT) {
            return;
        }
        User user = event.getUser();
        Nametag tag = user == null || user.getUUID() == null ? null : tags.get(user.getUUID());
        if (tag != null) {
            tag.input(new WrapperPlayClientPlayerInput(event).isShift());
        }
    }
}
