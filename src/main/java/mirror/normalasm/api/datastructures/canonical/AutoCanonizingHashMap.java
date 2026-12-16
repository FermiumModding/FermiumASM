package mirror.normalasm.api.datastructures.canonical;

import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import mirror.normalasm.api.NormalStringPool;

import java.util.Map;

public class AutoCanonizingHashMap<K, V> extends Object2ObjectOpenHashMap<K, V> {

    public AutoCanonizingHashMap() {
        super();
    }

    public AutoCanonizingHashMap(Map<K, V> map) {
        super(map);
    }

    public AutoCanonizingHashMap(AutoCanonizingArrayMap<K, V> map) {
        super(map.size() + 1);
        for (Map.Entry<K, V> entry : map.entrySet()) {
            super.put(entry.getKey(), entry.getValue());
        }
    }

    @Override
    public V put(K k, V v) {
        if (k instanceof String) {
            k = (K) NormalStringPool.canonicalize((String) k);
        }
        if (v instanceof String) {
            v = (V) NormalStringPool.canonicalize((String) v);
        }
        return super.put(k, v);
    }
}
