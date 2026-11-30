package local.gboard.asi;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Picture;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Build;
import android.provider.Settings;
import android.view.Display;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowManager;
import android.widget.ImageButton;
import android.widget.TextView;
import local.gboard.asi.haptics.DndHaptics;

/** Mirrors the actual toolbar key while the recognizer is detached from its editor. */
final class FloatingMic implements ViewTreeObserver.OnGlobalLayoutListener {
    private static final int HEADER_VOICE = 0x7f0b050b;
    private View root, source;
    private ViewTreeObserver observer;
    private Display display;
    private Picture face;
    private final Rect screen = new Rect();
    private final Rect clip = new Rect();
    private int themeMode, keyWidth, keyHeight;
    private WindowManager windows;
    private ImageButton button;
    private FloatingCaption caption;
    private final float tapX, tapY;

    FloatingMic(float tapX, float tapY) {
        this.tapX = tapX;
        this.tapY = tapY;
    }

    void watch(View keyboardChild) {
        close();
        if (!Settings.canDrawOverlays(keyboardChild.getContext())) return;
        root = keyboardChild.getRootView();
        observer = root.getViewTreeObserver();
        if (observer.isAlive()) observer.addOnGlobalLayoutListener(this);
        onGlobalLayout();
    }

    private boolean visibleKey(View key) {
        if (key == null || !key.isShown() || key.getRootView() != root) return false;
        float limit = 144 * key.getResources().getDisplayMetrics().density;
        return key.getWidth() > 0 && key.getHeight() > 0 && key.getWidth() <= limit && key.getHeight() <= limit;
    }

    private static boolean inside(View key, View ancestor) {
        for (ViewParent p = key.getParent(); p instanceof View; p = p.getParent())
            if (p == ancestor) return true;
        return false;
    }

    private View keyboardMic() {
        View header = root.findViewById(HEADER_VOICE);
        View boundHeader = null, fallback = null;
        for (View key : MicIndicator.boundKeys()) {
            if (!visibleKey(key)) continue;
            if (key == source) return key;
            int[] pos = new int[2];
            key.getLocationOnScreen(pos);
            if (tapX >= pos[0] && tapX < pos[0] + key.getWidth()
                    && tapY >= pos[1] && tapY < pos[1] + key.getHeight()) return key;
            if (header != null && (key == header || inside(key, header) || inside(header, key))) boundHeader = key;
            fallback = key;
        }
        if (boundHeader != null) return boundHeader;
        return visibleKey(header) ? header : fallback;
    }

    @Override public void onGlobalLayout() {
        if (root == null || !root.isAttachedToWindow()) return;
        View key = keyboardMic();
        if (key == null) return;
        Rect visible = new Rect();
        if (!key.getLocalVisibleRect(visible) || visible.isEmpty()) return;
        if (face != null && key == source && !visible.contains(clip)
                && keyWidth == key.getWidth() && keyHeight == key.getHeight()) return;

        Matrix transform = new Matrix();
        key.transformMatrixToGlobal(transform);
        float[] origin = {0f, 0f};
        transform.mapPoints(origin);
        RectF pixels = new RectF(visible);
        transform.mapRect(pixels);
        int[] xy = new int[2];
        key.getLocationOnScreen(xy);
        pixels.offset(xy[0] - origin[0], xy[1] - origin[1]);
        Rect location = new Rect();
        pixels.round(location);
        if (location.isEmpty()) return;
        int mode = key.getResources().getConfiguration().uiMode;
        if (source != key || face == null || themeMode != mode || !visible.equals(clip)
                || keyWidth != key.getWidth() || keyHeight != key.getHeight()) {
            Picture copy = new Picture();
            Canvas canvas = copy.beginRecording(visible.width(), visible.height());
            try {
                canvas.translate(-visible.left, -visible.top);
                key.draw(canvas); // Includes MicIndicator's live overlay, native background and styling.
            } catch (RuntimeException unavailable) {
                return;
            } finally {
                copy.endRecording();
            }
            face = copy;
            clip.set(visible);
            themeMode = mode;
            keyWidth = key.getWidth();
            keyHeight = key.getHeight();
            source = key;
        }
        screen.set(location);
        display = key.getDisplay();
    }

    private void unwatch() {
        if (observer != null && observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
        observer = null;
        root = null;
        source = null;
    }

    void show(Context ime, int session, TextView chip, String initialWords) {
        unwatch(); // The IME can now animate off screen. Keep the last real keyboard position.
        if (button != null || face == null || display == null || !display.isValid()
                || !Settings.canDrawOverlays(ime)) return;
        try {
            Context displayContext = ime.getApplicationContext().createDisplayContext(display);
            int type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
            Context context = Build.VERSION.SDK_INT >= 30
                    ? displayContext.createWindowContext(type, null) : displayContext;
            WindowManager wm = context.getSystemService(WindowManager.class);
            final Picture icon = face;
            ImageButton mic = new ImageButton(context) {
                @Override protected void onDraw(Canvas canvas) {
                    canvas.drawPicture(icon, new Rect(0, 0, getWidth(), getHeight()));
                }
            };
            mic.setStateListAnimator(null);
            mic.setBackground(null);
            mic.setPadding(0, 0, 0, 0);
            mic.setFocusable(false);
            mic.setSoundEffectsEnabled(false);
            mic.setOnTouchListener((view, event) -> {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
                    DndHaptics.feedback(view, HapticFeedbackConstants.KEYBOARD_TAP);
                return false;
            });
            mic.setContentDescription("Microphone listening. Tap to return to your original screen.");
            View.OnClickListener tap = view -> {
                if ((view != button && view != caption) || FocusGrace.id() != session || !FocusGrace.away()) return;
                FocusGrace.floatingTap(session);
            };
            mic.setOnClickListener(tap);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams(screen.width(), screen.height(),
                    type, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                    | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.x = screen.left;
            p.y = screen.top;
            p.setTitle("Gboard ASI listening microphone");
            Rect bounds = new Rect();
            if (Build.VERSION.SDK_INT >= 30) {
                p.setFitInsetsTypes(0);
                p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
                bounds.set(wm.getMaximumWindowMetrics().getBounds());
                p.x -= bounds.left;
                p.y -= bounds.top;
            } else {
                android.graphics.Point size = new android.graphics.Point();
                display.getRealSize(size);
                bounds.set(0, 0, size.x, size.y);
            }
            wm.addView(mic, p);
            windows = wm;
            button = mic;
            showCaption(context, chip, initialWords, tap, p, bounds);
        } catch (RuntimeException unavailable) {
            // Permission revocation, display removal, or window policy: the existing Stop notification stays live.
            close();
        }
    }

    private void showCaption(Context context, TextView chip, String initialWords, View.OnClickListener tap,
                             WindowManager.LayoutParams micParams, Rect bounds) {
        try {
            FloatingCaption label = new FloatingCaption(context, chip, initialWords);
            WindowManager.LayoutParams p = new WindowManager.LayoutParams();
            p.copyFrom(micParams);
            label.place(p, bounds, screen, chip.getHeight());
            label.setOnClickListener(tap);
            windows.addView(label, p);
            caption = label;
        } catch (RuntimeException unavailable) {
            // The microphone remains usable if window policy rejects the caption.
        }
    }

    void returnRequested() {
        if (button != null) button.setContentDescription("Microphone listening. Tap to stop dictation.");
        if (caption != null) caption.returnRequested();
    }

    void status(CharSequence text) {
        if (caption != null) caption.status(text);
    }

    void heard(String text) {
        if (caption != null) caption.heard(text);
    }

    void close() {
        unwatch();
        FloatingCaption oldCaption = caption;
        caption = null;
        if (oldCaption != null) {
            try { windows.removeViewImmediate(oldCaption); }
            catch (IllegalArgumentException removed) { /* Display already removed. */ }
        }
        ImageButton old = button;
        button = null;
        if (old != null) {
            try { windows.removeViewImmediate(old); }
            catch (IllegalArgumentException removed) { /* Display already removed. */ }
        }
        windows = null;
        display = null;
        face = null;
    }
}
