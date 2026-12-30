package android.content;

import android.os.Bundle;

/** Test double: the stub drops the action and extras, and its setComponent returns null. */
public class Intent {
    public static final String ACTION_BOOT_COMPLETED = "android.intent.action.BOOT_COMPLETED";
    public static final String ACTION_SCREEN_ON = "android.intent.action.SCREEN_ON";
    public static final String ACTION_MY_PACKAGE_REPLACED = "android.intent.action.MY_PACKAGE_REPLACED";
    public static final String ACTION_LOCKED_BOOT_COMPLETED = "android.intent.action.LOCKED_BOOT_COMPLETED";
    private final String action;
    private Bundle extras;

    public Intent() { this((String) null); }
    public Intent(String action) { this.action = action; }

    public String getAction() { return action; }
    public Intent setComponent(ComponentName component) { return this; }
    public Intent setClassName(String packageName, String className) { return this; }
    public Bundle getExtras() { return extras; }
    public boolean hasExtra(String key) { return extras != null && extras.containsKey(key); }
    public boolean getBooleanExtra(String key, boolean fallback) {
        return extras != null && extras.get(key) instanceof Boolean ? (Boolean) extras.get(key) : fallback;
    }
    public Intent withExtras(Bundle value) { extras = value; return this; }
}
