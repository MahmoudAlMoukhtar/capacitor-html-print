package io.github.mahmoudalmoukhtar.htmlprint;

import androidx.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;

/** A call's JSON options as an {@link OptionSource}. */
final class JsonOptionSource implements OptionSource {

    private final JSONObject json;

    JsonOptionSource(JSONObject json) {
        this.json = json;
    }

    @Nullable
    @Override
    public Object get(String key) {
        Object value = json.opt(key);
        if (value == null || value == JSONObject.NULL) {
            return null;
        }
        return value instanceof JSONObject ? new JsonOptionSource((JSONObject) value) : value;
    }

    @Override
    public Iterable<String> keys() {
        List<String> keys = new ArrayList<>();
        json.keys().forEachRemaining(keys::add);
        return keys;
    }
}
