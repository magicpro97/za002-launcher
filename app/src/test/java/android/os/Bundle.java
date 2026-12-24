package android.os;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** Test double: android.jar's stub forgets everything, and the class is final, so extras need this. */
public final class Bundle {
    private final Map<String, Object> map = new LinkedHashMap<>();

    public Bundle put(String key, Object value) { map.put(key, value); return this; }
    public Set<String> keySet() { return map.keySet(); }
    public boolean containsKey(String key) { return map.containsKey(key); }
    public Object get(String key) { return map.get(key); }
    public String getString(String key) { return map.get(key) instanceof String ? (String) map.get(key) : null; }
    public int getInt(String key) { return map.get(key) instanceof Integer ? (Integer) map.get(key) : 0; }
}
