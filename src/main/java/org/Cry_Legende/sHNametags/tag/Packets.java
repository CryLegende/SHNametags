package org.Cry_Legende.sHNametags.tag;

import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataType;
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.wrapper.PacketWrapper;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBundle;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSetPassengers;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity;
import org.Cry_Legende.sHNametags.text.Wire;
import org.Cry_Legende.socle.Numeros;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Paquets envoyés pour un affichage de texte (numéros des données d'entité demandés au serveur, écrits dans sa version ;
 * ViaVersion les traduit pour les autres clients).
 */
final class Packets {

    static final int POSE = Numeros.POSE;
    static final int TRANSLATION = Numeros.DECALAGE;
    static final int SCALE = Numeros.ECHELLE;
    static final int BILLBOARD = Numeros.FACE_AU_JOUEUR;
    static final int VIEW_RANGE = Numeros.PORTEE;
    static final int TEXT = Numeros.TEXTE;
    static final int LINE_WIDTH = Numeros.LARGEUR_LIGNE;
    static final int BACKGROUND = Numeros.FOND;
    static final int OPACITY = Numeros.OPACITE_TEXTE;
    static final int STYLE = Numeros.STYLE_TEXTE;
    static final byte SHADOW_FLAG = 0x01;
    static final byte SEE_THROUGH_FLAG = 0x02;

    private Packets() {
    }

    static WrapperPlayServerSpawnEntity spawn(int id, UUID uuid, double x, double y, double z) {
        return new WrapperPlayServerSpawnEntity(id, Optional.of(uuid), EntityTypes.TEXT_DISPLAY, new Vector3d(x, y, z),
                0f, 0f, 0f, 0, Optional.of(new Vector3d(0, 0, 0)));
    }

    static WrapperPlayServerDestroyEntities destroy(int... ids) {
        return new WrapperPlayServerDestroyEntities(ids);
    }

    /** Passagers du porteur : ceux des autres d'abord, nos affichages à la fin. */
    static WrapperPlayServerSetPassengers passengers(int vehicle, int[] base, int[] displays) {
        int[] all = new int[base.length + displays.length];
        System.arraycopy(base, 0, all, 0, base.length);
        System.arraycopy(displays, 0, all, base.length, displays.length);
        return new WrapperPlayServerSetPassengers(vehicle, all);
    }

    static WrapperPlayServerEntityMetadata metadata(int id, List<EntityData<?>> data) {
        return new WrapperPlayServerEntityMetadata(id, data);
    }

    static WrapperPlayServerEntityMetadata pose(int id, boolean crouching) {
        return new WrapperPlayServerEntityMetadata(id, List.of(
                new EntityData<>(POSE, EntityDataTypes.ENTITY_POSE, crouching ? EntityPose.CROUCHING : EntityPose.STANDING)));
    }

    static EntityData<Vector3f> translation(float y) {
        return new EntityData<>(TRANSLATION, EntityDataTypes.VECTOR3F, new Vector3f(0f, y, 0f));
    }

    static EntityData<Vector3f> scale(float s) {
        return new EntityData<>(SCALE, EntityDataTypes.VECTOR3F, new Vector3f(s, s, s));
    }

    static EntityData<Byte> billboard(byte b) {
        return new EntityData<>(BILLBOARD, EntityDataTypes.BYTE, b);
    }

    static EntityData<Float> viewRange(float r) {
        return new EntityData<>(VIEW_RANGE, EntityDataTypes.FLOAT, r);
    }

    /**
     * Texte déjà écrit en NBT réseau ({@link Wire.Text#nbt()}) : même numéro de type que le texte de PacketEvents, les
     * octets copiés tels quels pour chaque joueur. Null si cette version de PacketEvents ne permet pas de le construire
     * (le texte repasse alors par PacketEvents, comme avant).
     */
    private static final EntityDataType<byte[]> RAW_TEXT = rawText();

    private static EntityDataType<byte[]> rawText() {
        try {
            return new EntityDataType<>(EntityDataTypes.ADV_COMPONENT.getRegistryData(), w -> null, PacketWrapper::writeBytes);
        } catch (RuntimeException | LinkageError e) {
            return null;
        }
    }

    static EntityData<?> text(Wire.Text t) {
        if (t.nbt() != null && RAW_TEXT != null) {
            return new EntityData<>(TEXT, RAW_TEXT, t.nbt());
        }
        return new EntityData<>(TEXT, EntityDataTypes.ADV_COMPONENT, t.component());
    }

    /** Boîte de l'affichage, comptée depuis lui vers le haut : hors de l'écran, le jeu ne le dessine plus. Sans elle, toujours. */
    static EntityData<Float> width(float w) {
        return new EntityData<>(Numeros.LARGEUR, EntityDataTypes.FLOAT, w);
    }

    static EntityData<Float> height(float h) {
        return new EntityData<>(Numeros.HAUTEUR, EntityDataTypes.FLOAT, h);
    }

    static EntityData<Integer> lineWidth(int w) {
        return new EntityData<>(LINE_WIDTH, EntityDataTypes.INT, w);
    }

    static EntityData<Integer> background(int argb) {
        return new EntityData<>(BACKGROUND, EntityDataTypes.INT, argb);
    }

    static EntityData<Byte> opacity(byte o) {
        return new EntityData<>(OPACITY, EntityDataTypes.BYTE, o);
    }

    static EntityData<Byte> style(boolean shadow, boolean seeThrough) {
        return new EntityData<>(STYLE, EntityDataTypes.BYTE, (byte) ((shadow ? SHADOW_FLAG : 0) | (seeThrough ? SEE_THROUGH_FLAG : 0)));
    }

    /** Envoie dans l'ordre et vide le tampon ; {@code bundle} : le client les traite dans la même image. */
    static void send(User user, boolean bundle, PacketWrapper<?>... packets) {
        write(user, bundle, packets);
        flush(user);
    }

    /** Écrit dans l'ordre sans vider le tampon (un seul envoi pour toute une série, voir {@link Link}). */
    static void write(User user, boolean bundle, PacketWrapper<?>... packets) {
        if (user == null || packets.length == 0) {
            return;
        }
        try {
            boolean b = bundle && packets.length > 1;
            if (b) {
                user.writePacket(new WrapperPlayServerBundle());
            }
            for (PacketWrapper<?> p : packets) {
                user.writePacket(p);
            }
            if (b) {
                user.writePacket(new WrapperPlayServerBundle());
            }
        } catch (RuntimeException ignored) {
            // joueur en cours de déconnexion
        }
    }

    static void flush(User user) {
        if (user == null) {
            return;
        }
        try {
            user.flushPackets();
        } catch (RuntimeException ignored) {
            // joueur en cours de déconnexion
        }
    }
}
