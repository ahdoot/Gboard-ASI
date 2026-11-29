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
    // Only display headers and focused activity identifiers cross back into the IME.
    private static final String SNAPSHOT = "/system/bin/dumpsys -t 2 window displays"
            + " | /system/bin/toybox grep -E '^[[:space:]]*(Display: mDisplayId=|mFocusedApp=)'";
    final String packageName;
    private final int user;
    private boolean sealed;
    private int taskId = -1;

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
            int id = snapshot(displayId);
            synchronized (this) { if (!sealed) taskId = id; }
        });
    }

    // A slow lookup (including a root prompt) must never latch onto the next editor.
    synchronized void seal() { sealed = true; }

    private int snapshot(int displayId) {
        Process process = null;
        try {
            process = new ProcessBuilder("su", "-c", SNAPSHOT).redirectErrorStream(true).start();
            if (!process.waitFor(5, TimeUnit.SECONDS) || process.exitValue() != 0) return -1;
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                return focusedTask(lines, displayId, user, packageName);
            }
        } catch (IOException | SecurityException unavailable) {
            return -1;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return -1;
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
        boolean targetDisplay = false;
        String line;
        while ((line = lines.readLine()) != null) {
            line = line.trim();
            if (line.startsWith("Display:")) {
                Matcher header = display.matcher(line);
                targetDisplay = header.matches() && Integer.toString(displayId).equals(header.group(1));
            } else if (targetDisplay && line.startsWith("mFocusedApp=")) {
                Matcher record = activity.matcher(line);
                if (record.matches() && Integer.toString(user).equals(record.group(1))
                        && pkg.equals(record.group(2))
                        && (record.group(4) == null || Integer.toString(displayId).equals(record.group(4)))) {
                    try {
                        int id = Integer.parseInt(record.group(3));
                        return id > 0 ? id : -1;
                    } catch (NumberFormatException invalid) { return -1; }
                }
                return -1;
            }
        }
        return -1;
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
