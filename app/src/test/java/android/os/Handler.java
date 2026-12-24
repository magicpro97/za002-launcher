package android.os;

import java.util.ArrayList;
import java.util.List;

/**
 * Test double for android.jar's stub. With no [clock] it does nothing, exactly like the stub the
 * other tests run on; with one, posted work runs in due order when the test advances the clock.
 */
public class Handler {
    public interface Callback { boolean handleMessage(Message msg); }

    public static final class Clock {
        private static final class Task { Handler owner; Runnable run; long at; }
        private final List<Task> tasks = new ArrayList<>();
        public long now;

        public void advance(long ms) {
            long end = now + ms;
            while (true) {
                Task next = null;
                for (Task t : tasks) if (t.at <= end && (next == null || t.at < next.at)) next = t;
                if (next == null) break;
                tasks.remove(next);
                now = Math.max(now, next.at);
                next.run.run();
            }
            now = end;
        }

        public int pending() { return tasks.size(); }
    }

    public static volatile Clock clock;
    private final Clock mine = clock;

    public Handler() {}
    public Handler(Looper looper) {}
    public Handler(Looper looper, Callback callback) {}

    public final Looper getLooper() { return null; }
    public void handleMessage(Message msg) {}
    public final boolean post(Runnable r) { return postDelayed(r, 0); }

    public final boolean postDelayed(Runnable r, long delay) {
        if (mine == null) return false;
        Clock.Task t = new Clock.Task();
        t.owner = this; t.run = r; t.at = mine.now + delay;
        return mine.tasks.add(t);
    }

    public final boolean postAtFrontOfQueue(Runnable r) { return postDelayed(r, 0); }

    public final void removeCallbacks(Runnable r) {
        if (mine != null) mine.tasks.removeIf(t -> t.owner == this && t.run == r);
    }

    public final void removeCallbacksAndMessages(Object token) {
        if (mine != null) mine.tasks.removeIf(t -> t.owner == this);
    }

    public final boolean sendEmptyMessage(int what) { return false; }
    public final boolean sendEmptyMessageDelayed(int what, long delay) { return false; }
    public final boolean sendMessage(Message msg) { return false; }
    public final void removeMessages(int what) {}
    public final boolean hasMessages(int what) { return false; }
    public final Message obtainMessage(int what) { return null; }
    public final Message obtainMessage(int what, Object obj) { return null; }
}
