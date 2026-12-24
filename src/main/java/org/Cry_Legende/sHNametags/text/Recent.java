package org.Cry_Legende.sHNametags.text;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Cache borné, utilisable depuis tout fil : deux générations de {@code max} entrées. Quand la jeune est pleine, elle devient
 * l'ancienne et une neuve commence ; une entrée encore demandée passe de l'une à l'autre sans être refaite, les autres
 * partent. Rien n'est jamais vidé d'un coup : pas de tick où tout serait à refaire.
 */
final class Recent<K, V> {

    private final int max;
    private volatile ConcurrentHashMap<K, V> young = new ConcurrentHashMap<>();
    private volatile Map<K, V> old = Map.of();

    Recent(int max) {
        this.max = max;
    }

    /** Valeur de la clé, faite par {@code make} si elle manque ; la même instance pour tous ceux qui la demandent. */
    V get(K key, Function<K, V> make) {
        ConcurrentHashMap<K, V> now = young;
        V v = now.get(key);
        if (v != null) {
            return v;
        }
        v = old.get(key);
        if (v == null) {
            v = make.apply(key);
        }
        if (now.size() >= max) {
            now = turn(now);
        }
        V first = now.putIfAbsent(key, v);
        return first == null ? v : first;
    }

    private synchronized ConcurrentHashMap<K, V> turn(ConcurrentHashMap<K, V> full) {
        if (young == full) {
            old = full;
            young = new ConcurrentHashMap<>();
        }
        return young;
    }
}
