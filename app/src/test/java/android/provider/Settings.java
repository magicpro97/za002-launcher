package android.provider;

import android.content.ContentResolver;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Test double: the vendor mirrors speed, gear and battery into Settings.System. */
public final class Settings {
    public static final class System {
        public static final Map<String, Integer> values = new ConcurrentHashMap<>();

        public static volatile java.util.function.Consumer<String> beforeRead;
        public static int getInt(ContentResolver resolver, String key, int fallback) {
            int value = values.getOrDefault(key, fallback);
            java.util.function.Consumer<String> hook = beforeRead;
            if (hook != null) hook.accept(key);
            return value;
        }
    }

    public static final class Secure {
        public static int getInt(ContentResolver resolver, String key, int fallback) { return 0; }
        public static String getString(ContentResolver resolver, String key) { return null; }
    }

    public static final class Global {
        public static int getInt(ContentResolver resolver, String key, int fallback) { return 0; }
        public static String getString(ContentResolver resolver, String key) { return null; }
    }
}
