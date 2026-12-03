package local.gboard.asi;

import android.app.ActivityManager;
import android.content.Context;
import android.inputmethodservice.InputMethodService;
import android.view.Display;
import android.view.inputmethod.InputBinding;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Remembers the focused task while the original editor is still attached. */
final class OriginApp {
    // Android assigns a block of 100,000 Linux UIDs to each Android user (UserHandle.PER_USER_RANGE).
    private static final int UIDS_PER_USER = 100000;
    private static final Executor lookup = Executors.newSingleThreadExecutor();
    private static final Pattern display = Pattern.compile("Display: mDisplayId=(\\d+)\\b.*");
    private static final Pattern activity = Pattern.compile(
            "mFocusedApp=ActivityRecord\\{\\S+ u(\\d+) ([^/\\s]+)/\\S+ t(\\d+)(?: d(\\d+))?\\}");
    private static final Pattern window = Pattern.compile(
            "mCurrentFocus=Window\\{([0-9a-fA-F]+) u(\\d+) ([^/\\s]+)/[^\\s}]+\\}");
    // Read window identity only. Never request view trees or the contents of a draft.
    private static final String SNAPSHOT = "/system/bin/dumpsys -t 2 window displays"
            + " | /system/bin/toybox grep -E '^[[:space:]]*(Display: mDisplayId=|mFocusedApp=|mCurrentFocus=|mTopFocusedDisplayId=)'";
    final String packageName;
    private final int user;
    private boolean sealed;
    private int taskId = -1, originDisplay = -1;
    private String windowId;

    static final class Focus {
        int task = -1;
        String window;
    }

    OriginApp(InputMethodService ime, String packageName) {
        this.packageName = packageName;
        InputBinding binding = ime.getCurrentInputBinding();
        user = binding == null || binding.getUid() < 0 ? -1 : binding.getUid() / UIDS_PER_USER;
    }

    void capture(Display screen) {
        if (screen == null || !screen.isValid() || user < 0 || packageName == null) return;
        final int displayId = screen.getDisplayId();
        lookup.execute(() -> {
            synchronized (this) { if (sealed) return; }
            Focus result = snapshot(displayId);
            synchronized (this) {
                if (!sealed && result != null) {
                    taskId = result.task;
                    originDisplay = displayId;
                    windowId = result.window;
                }
            }
        });
    }

    // A slow lookup (including a root prompt) must never latch onto the next editor.
    synchronized void seal() { sealed = true; }

    // A single off-thread comparison, only when the composer vanished before it
    // could report a reset and the original return-to-app lookup succeeded.
    synchronized void ifStillFocused(Runnable confirmed) {
        if (taskId <= 0 || windowId == null) return;
        final int task = taskId, screen = originDisplay;
        final String token = windowId;
        lookup.execute(() -> {
            Focus now = snapshot(screen);
            if (now != null && now.task == task && token.equals(now.window)) confirmed.run();
        });
    }

    private Focus snapshot(int displayId) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", SNAPSHOT).redirectErrorStream(true).start();
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) return null;
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                return readFocus(lines, displayId, user, packageName);
            }
        } catch (IOException | SecurityException unavailable) {
            return null;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return null;
        } finally {
            if (process != null) {
                process.destroyForcibly();
                try { process.getInputStream().close(); } catch (IOException ignored) {}
                try { process.getOutputStream().close(); } catch (IOException ignored) {}
                try { process.getErrorStream().close(); } catch (IOException ignored) {}
            }
        }
    }

    static int focusedTask(BufferedReader lines, int displayId, int user, String pkg) throws IOException {
        return readFocus(lines, displayId, user, pkg).task;
    }

    static Focus readFocus(BufferedReader lines, int displayId, int user, String pkg) throws IOException {
        Focus focus = new Focus();
        boolean targetDisplay = false, otherTopDisplay = false;
        String line;
        while ((line = lines.readLine()) != null) {
            line = line.trim();
            if (line.startsWith("mTopFocusedDisplayId=")) {
                otherTopDisplay = !line.equals("mTopFocusedDisplayId=" + displayId);
            } else if (line.startsWith("Display:")) {
                Matcher header = display.matcher(line);
                targetDisplay = header.matches() && Integer.toString(displayId).equals(header.group(1));
            } else if (targetDisplay && line.startsWith("mFocusedApp=")) {
                Matcher record = activity.matcher(line);
                focus.task = -1;
                if (record.matches() && Integer.toString(user).equals(record.group(1))
                        && pkg.equals(record.group(2))
                        && (record.group(4) == null || Integer.toString(displayId).equals(record.group(4)))) {
                    try {
                        int id = Integer.parseInt(record.group(3));
                        if (id > 0) focus.task = id;
                    } catch (NumberFormatException ignored) { /* Unknown task. */ }
                }
            } else if (targetDisplay && line.startsWith("mCurrentFocus=")) {
                Matcher record = window.matcher(line);
                focus.window = record.matches() && Integer.toString(user).equals(record.group(2))
                        && pkg.equals(record.group(3)) ? record.group(1) : null;
            }
        }
        if (otherTopDisplay) focus.window = null;
        return focus;
    }

    synchronized boolean resume(Context context) {
        if (taskId <= 0) return false;
        try {
            context.getSystemService(ActivityManager.class).moveTaskToFront(taskId, 0);
            return true;
        } catch (RuntimeException unavailable) {
            return false;
        }
    }
}
