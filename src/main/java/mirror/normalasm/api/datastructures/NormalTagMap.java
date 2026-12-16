package mirror.normalasm.api.datastructures;

import com.google.common.collect.Iterators;
import it.unimi.dsi.fastutil.objects.Object2ObjectArrayMap;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import mirror.normalasm.api.NormalStringPool;
import mirror.normalasm.config.NormalConfig;

import javax.annotation.Nonnull;
import java.util.AbstractSet;
import java.util.Collection;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

public class NormalTagMap<K, V> implements Map<K, V> {

    private static final class TagStrings {
        static final NormalStringPool.WeakPool STRINGS = new NormalStringPool.WeakPool(4096);
    }

    private Map<K, V> map;
    private final int threshold;
    private final boolean canonicalizeString;

    public NormalTagMap() {
        this(0);
    }

    public NormalTagMap(int expectedSize) {
        this(NormalConfig.instance.optimizeNBTTagCompoundMapThreshold, NormalConfig.instance.nbtBackingMapStringCanonicalization, NormalConfig.instance.optimizeNBTTagCompoundBackingMap, expectedSize);
    }

    public NormalTagMap(int threshold, boolean canonicalizeString, boolean optimizeMap) {
        this(threshold, canonicalizeString, optimizeMap, 0);
    }

    private NormalTagMap(int threshold, boolean canonicalizeString, boolean optimizeMap, int expectedSize) {
        this.threshold = optimizeMap ? threshold : -1;
        this.canonicalizeString = canonicalizeString;
        if (!optimizeMap) {
            this.map = new Object2ObjectOpenHashMap<>();
        } else if (expectedSize == 0) {
            this.map = new Object2ObjectArrayMap<>();
        } else if (threshold >= 0 && expectedSize > threshold) {
            this.map = new Object2ObjectOpenHashMap<>(threshold + 1);
        } else {
            this.map = new Object2ObjectArrayMap<>(expectedSize);
        }
    }

    @Override
    public int size() {
        return this.map.size();
    }

    @Override
    public boolean isEmpty() {
        return this.map.isEmpty();
    }

    @Override
    public boolean containsKey(Object key) {
        return this.map.containsKey(key);
    }

    @Override
    public boolean containsValue(Object value) {
        return this.map.containsValue(value);
    }

    @Override
    public V get(Object key) {
        return this.map.get(key);
    }

    @Override
    @SuppressWarnings("unchecked")
    public V put(K key, V value) {
        if (this.canonicalizeString) {
            if (key instanceof String) {
                key = (K) TagStrings.STRINGS.intern((String) key);
            }
            if (value instanceof String) {
                value = (V) TagStrings.STRINGS.intern((String) value);
            }
        }
        if (this.size() == this.threshold) {
            promoteIfNeeded(key);
        }
        return this.map.put(key, value);
    }

    private void promoteIfNeeded(K key) {
        if (!(this.map instanceof Object2ObjectArrayMap) || this.map.containsKey(key)) {
            return;
        }
        Object2ObjectOpenHashMap<K, V> promoted = new Object2ObjectOpenHashMap<>(this.threshold + 1);
        for (Map.Entry<K, V> entry : this.map.entrySet()) {
            promoted.put(entry.getKey(), entry.getValue());
        }
        this.map = promoted;
    }

    @Override
    public V remove(Object key) {
        return this.map.remove(key);
    }

    @Override
    public void putAll(Map<? extends K, ? extends V> m) {
        m.forEach(this::put);
    }

    @Override
    public void clear() {
        if (this.threshold != -1 && this.map instanceof Object2ObjectOpenHashMap) {
            this.map = new Object2ObjectArrayMap<>();
        } else {
            this.map.clear();
        }
    }

    @Nonnull
    @Override
    public Set<K> keySet() {
        if (this.threshold == -1 && this.map instanceof Object2ObjectOpenHashMap) {
            return this.map.keySet();
        }
        return new AbstractSet<K>() {
            @Override
            public int size() {
                return map.size();
            }

            @Override
            public boolean contains(Object key) {
                return map.containsKey(key);
            }

            @Override
            public boolean remove(Object key) {
                int size = map.size();
                map.remove(key);
                return map.size() != size;
            }

            @Override
            public void clear() {
                NormalTagMap.this.clear();
            }

            @Override
            public Iterator<K> iterator() {
                if (map instanceof Object2ObjectArrayMap) {
                    Object2ObjectArrayMap<K, V> array = (Object2ObjectArrayMap<K, V>) map;
                    return Iterators.transform(array.object2ObjectEntrySet().fastIterator(), Entry::getKey);
                }
                return map.keySet().iterator();
            }
        };
    }

    @Nonnull
    @Override
    public Collection<V> values() {
        return this.map.values();
    }

    @Override
    public Set<Entry<K, V>> entrySet() {
        return this.map.entrySet();
    }

    @Override
    public boolean equals(Object obj) {
        if (obj == this) {
            return true;
        }
        if (!(obj instanceof Map)) {
            return false;
        }
        Map o = (Map) obj;
        if (o.size() != this.size()) {
            return false;
        }
        return this.entrySet().containsAll(o.entrySet());
    }

    @Override
    public int hashCode() {
        return this.map.hashCode();
    }

    @Override
    public String toString() {
        return this.map.toString();
    }

}