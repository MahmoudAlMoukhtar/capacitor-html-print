package io.github.mahmoudalmoukhtar.htmlprint;

import java.util.LinkedHashMap;
import java.util.Map;

/** Options built from key/value pairs, the way JavaScript would pass them. */
final class MapOptionSource implements OptionSource {

    private final Map<String, Object> values = new LinkedHashMap<>();

    static MapOptionSource of(Object... pairs) {
        MapOptionSource source = new MapOptionSource();
        for (int i = 0; i < pairs.length; i += 2) {
            source.values.put((String) pairs[i], pairs[i + 1]);
        }
        return source;
    }

    @Override
    public Object get(String key) {
        return values.get(key);
    }

    @Override
    public Iterable<String> keys() {
        return values.keySet();
    }
}
