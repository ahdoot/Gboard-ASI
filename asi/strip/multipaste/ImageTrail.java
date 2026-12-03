import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.AsyncTask;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
import java.util.concurrent.FutureTask;

/** Adds secondary previews only for the lifetime of an existing native image suggestion. */
public final class ImageTrail extends LinearLayout {
    private static final int OPT_IN = 0x7f140914;
    private static final int HISTORY_THRESHOLD = 0x7f140919;
    // Gboard retains pinned items (bit 1) and special items (bit 2) across its age cutoff.
    private static final String RECENT_IMAGES = "uri IS NOT NULL AND uri != '' AND "
        + "COALESCE(sensitive, 0) = 0 AND timestamp < ? AND ((item_type & 3) != 0 OR timestamp >= ?)";
    private final View primary;
    private final fku latest;
    private final fks owner;
    private final EditorInfo editor;
    private final pvp location;
    private int generation;
    private FutureTask<Void> loading;
    private boolean loaded;
    private static final int LAST_PASTED = 0x7f140912;
    private static final long EDITOR_HANDOFF_MS = 2000;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    // Owned by one native clipboard helper. No clipboard items are persisted here.
    static final class Batch {
        final fku anchor;
        final HashSet<String> used = new HashSet<>();
        final ArrayDeque<fku> queue = new ArrayDeque<>();
        EditorInfo editor;
        long handoffUntil;
        boolean committing;
        boolean recovered;

        Batch(fku anchor, EditorInfo editor) {
            this.anchor = anchor;
            this.editor = editor;
        }

        boolean matches(fku image) {
            return anchor.asiTimestamp() == image.asiTimestamp() && Objects.equals(anchor.j(), image.j());
        }
    }

    public static void checkAnchor(fks owner) {
        Batch batch = owner.asiBatch;
        if (batch != null && (owner.j == null || owner.j.isEmpty()
            || !batch.matches((fku) owner.j.get(0)))) owner.asiBatch = null;
    }

    // Only the suggestion-host dismissal callback takes this path. Deleting a
    // clip, expiry, or an explicit dismissal still uses the regular native reset.
    public static void dismissed(fks owner) {
        Batch batch = owner.asiBatch;
        if (batch == null || batch.recovered || SystemClock.uptimeMillis() >= batch.handoffUntil) {
            owner.d(7);
            return;
        }
        batch.recovered = true;
        MAIN.post(() -> {
            if (owner.asiBatch == batch && owner.l != null && batch.editor == owner.l
                && allowsHistory(owner.l) && SystemClock.uptimeMillis() < batch.handoffUntil) {
                owner.m = true;
                owner.j();
            }
        });
    }

    // Called before Gboard rebuilds suggestions for a (possibly replacement) editor.
    public static void bindEditor(fks owner, EditorInfo next) {
        Batch batch = owner.asiBatch;
        if (batch == null) return;
        EditorInfo previous = batch.editor;
        boolean sameApp = next != null && previous.packageName != null
            && previous.packageName.equals(next.packageName);
        boolean justPasted = SystemClock.uptimeMillis() <= batch.handoffUntil;
        boolean sameField = sameApp && previous.fieldId == next.fieldId
            && Objects.equals(previous.fieldName, next.fieldName);
        // Messages can replace its text field as SMS becomes MMS. Only accept that
        // handoff right after a tap and while the new editor still accepts images.
        boolean messages = sameApp && "com.google.android.apps.messaging".equals(next.packageName);
        if (allowsHistory(next) && sameApp && (next == previous || (justPasted && (sameField || messages)))
            && acceptsImages(next)) {
            if (!sameField && next != previous) {
                // A tap queued for a previous field must never insert on its own
                // in a differently identified field. The remaining tiles can be tapped again.
                fku inFlight = batch.committing ? batch.queue.peekFirst() : null;
                batch.queue.clear();
                if (inFlight != null) batch.queue.addFirst(inFlight);
            }
            batch.editor = next;
            owner.m = true;
        } else {
            owner.d(1);
        }
    }

    private static boolean acceptsImages(EditorInfo info) {
        return info.contentMimeTypes != null && java.util.Arrays.stream(info.contentMimeTypes)
            .anyMatch(type -> type != null && (type.startsWith("image/") || type.equals("*/*")));
    }

    public static View wrap(View chip, fks owner, fku latest, pvp location) {
        if (owner.asiBatch != null && !owner.asiBatch.matches(latest)) owner.asiBatch = null;
        if (latest.m() || latest.j() == null || !allowsHistory(owner.l)
            || !qou.I(chip.getContext()).x(OPT_IN, false)) return chip;
        return new ImageTrail(chip, owner, latest, location);
    }

    private ImageTrail(View chip, fks owner, fku latest, pvp location) {
        super(chip.getContext());
        this.primary = chip;
        this.owner = owner;
        this.latest = latest;
        this.location = location;
        this.editor = owner.l;
        chip.setOnClickListener(v -> select(latest));
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBaselineAligned(false);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        ViewGroup.LayoutParams original = chip.getLayoutParams();
        if (original != null) setLayoutParams(original);
        addView(chip, new LayoutParams(LayoutParams.WRAP_CONTENT,
            original == null ? LayoutParams.WRAP_CONTENT : original.height));
    }

    static boolean allowsHistory(EditorInfo editor) {
        if (editor == null || editor.inputType == InputType.TYPE_NULL
            || (editor.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0) return false;
        int kind = editor.inputType & InputType.TYPE_MASK_CLASS;
        int variation = editor.inputType & InputType.TYPE_MASK_VARIATION;
        if (kind == InputType.TYPE_CLASS_NUMBER) return variation != InputType.TYPE_NUMBER_VARIATION_PASSWORD;
        return kind != InputType.TYPE_CLASS_TEXT || (variation != InputType.TYPE_TEXT_VARIATION_PASSWORD
            && variation != InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            && variation != InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        loaded = false;
        syncUsed();
        int token = ++generation;
        loading = new FutureTask<>(() -> { load(token); return null; });
        AsyncTask.THREAD_POOL_EXECUTOR.execute(loading);
    }

    @Override protected void onDetachedFromWindow() {
        ++generation;
        if (loading != null) loading.cancel(true);
        loading = null;
        loaded = false;
        if (getChildCount() > 1) removeViews(1, getChildCount() - 1);
        super.onDetachedFromWindow();
    }

    @Override public boolean performClick() {
        if (primary.getVisibility() == VISIBLE) return primary.performClick();
        return getChildCount() > 1 && getChildAt(1).performClick();
    }

    private boolean current(int token) {
        return token == generation && isAttachedToWindow() && owner.l == editor
            && allowsHistory(editor) && qou.I(getContext()).x(OPT_IN, false);
    }

    private Cursor query(String extra, String... extraArgs) {
        Context context = getContext();
        qou prefs = qou.I(context);
        if (!prefs.x(OPT_IN, false)) return null;
        long cutoff = Math.max(prefs.m(HISTORY_THRESHOLD, 0),
            System.currentTimeMillis() - fmb.a(context));
        String[] args = new String[extraArgs.length + 2];
        args[0] = Long.toString(latest.asiTimestamp());
        args[1] = Long.toString(cutoff);
        System.arraycopy(extraArgs, 0, args, 2, extraArgs.length);
        return context.getContentResolver().query(fmb.d(context, 2, -1), null,
            RECENT_IMAGES + extra, args, "timestamp DESC, _id DESC");
    }

    private void load(int token) {
        HashSet<String> seen = new HashSet<>();
        seen.add(latest.j());
        int count = 0;
        try (Cursor rows = query("")) {
            while (rows != null && count < 2 && !Thread.currentThread().isInterrupted() && rows.moveToNext()) {
                fku image = fmb.e(getContext(), rows);
                if (image == null || image.m() || image.j() == null || !seen.add(image.j())) continue;
                Uri uri = Uri.parse(image.j());
                if (!"content".equals(uri.getScheme())) continue;
                String mime = image.g.i;
                if (mime == null || mime.isEmpty()) mime = ryb.d(uri);
                if (mime == null || !mime.startsWith("image/") || !nvc.p(editor, mime)) continue;
                Bitmap bitmap;
                try {
                    int target = dp(27);
                    bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContext().getContentResolver(), uri),
                        (decoder, info, source) -> {
                            Size size = info.getSize();
                            float scale = Math.min(1f, (float) target / Math.max(size.getWidth(), size.getHeight()));
                            decoder.setTargetSize(Math.max(1, Math.round(size.getWidth() * scale)),
                                Math.max(1, Math.round(size.getHeight() * scale)));
                        });
                } catch (IOException | RuntimeException unavailable) {
                    continue;
                }
                final int rank = ++count + 1;
                post(() -> { if (current(token) && !used(image)) addTile(image, bitmap, rank); });
            }
        } catch (RuntimeException unavailable) {
            // A locked or changing clipboard must never interrupt the original chip.
        } finally {
            post(() -> {
                if (!current(token)) return;
                loaded = true;
                finishIfEmpty();
            });
        }
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private void addTile(fku image, Bitmap bitmap, int rank) {
        FrameLayout target = new FrameLayout(getContext());
        ImageView preview = new ImageView(getContext());
        preview.setImageBitmap(bitmap);
        preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(0xffdddddd);
        shape.setCornerRadius(dp(5));
        preview.setBackground(shape);
        preview.setClipToOutline(true);
        preview.setAlpha(rank == 2 ? .87f : .75f);
        preview.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        target.addView(preview, new FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER));
        target.setContentDescription(rank == 2 ? "Paste second most recent image" : "Paste third most recent image");
        target.setFocusable(true);
        target.setTag(image);
        target.setOnClickListener(v -> select(image));
        addView(target, new LayoutParams(dp(38), LayoutParams.MATCH_PARENT));
    }

    private boolean used(fku image) {
        Batch batch = owner.asiBatch;
        return batch != null && batch.matches(latest) && batch.used.contains(image.j());
    }

    private void syncUsed() {
        primary.setVisibility(used(latest) ? GONE : VISIBLE);
        for (int i = getChildCount() - 1; i >= 1; i--) {
            View tile = getChildAt(i);
            if (used((fku) tile.getTag())) removeView(tile);
        }
    }

    private void finishIfEmpty() {
        Batch batch = owner.asiBatch;
        if (batch != null && batch.matches(latest) && loaded && isAttachedToWindow()
            && owner.l == editor && batch.queue.isEmpty() && !batch.committing
            && used(latest) && getChildCount() == 1) owner.d(1);
    }

    private void select(fku image) {
        if (!current(generation) || !isShown() || used(image)) return;
        Batch batch = owner.asiBatch;
        if (batch == null) owner.asiBatch = batch = new Batch(latest, editor);
        if (!batch.matches(latest) || batch.editor != editor) return;
        for (fku queued : batch.queue) {
            if (Objects.equals(queued.j(), image.j())) return;
        }
        batch.queue.addLast(image);
        if (batch.queue.size() == 1) start(batch);
    }

    private void start(Batch batch) {
        if (owner.asiBatch != batch || batch.queue.isEmpty()) return;
        fku image = batch.queue.getFirst();
        if (batch.matches(image)) {
            commit(batch, image, true);
            return;
        }
        AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> {
            boolean retained = false;
            try (Cursor row = query(" AND _id = ? AND uri = ? AND timestamp = ?",
                    Long.toString(image.d), image.j(), Long.toString(image.asiTimestamp()))) {
                retained = row != null && row.moveToFirst();
            } catch (RuntimeException unavailable) { /* The clipboard can change during a tap. */ }
            final boolean exists = retained;
            MAIN.post(() -> commit(batch, image, exists));
        });
    }

    private ImageTrail liveView(Batch batch) {
        if (current(generation) && isShown() && batch.editor == editor) return this;
        for (View view : owner.t.keySet()) {
            if (!(view instanceof ImageTrail)) continue;
            ImageTrail trail = (ImageTrail) view;
            if (batch.matches(trail.latest) && trail.current(trail.generation)
                && trail.editor == batch.editor && trail.isShown()) return trail;
        }
        return null;
    }

    private void commit(Batch batch, fku image, boolean retained) {
        if (owner.asiBatch != batch || batch.queue.peekFirst() != image) return;
        ImageTrail live = liveView(batch);
        if (live == null) {
            // Only wait for an explicit tap already queued during a successful attachment.
            if (SystemClock.uptimeMillis() < batch.handoffUntil) {
                MAIN.postDelayed(() -> commit(batch, image, retained), 40);
            } else {
                batch.queue.clear();
            }
            return;
        }
        boolean accepted = false;
        if (retained) {
            batch.committing = true;
            batch.recovered = false;
            long previousDeadline = batch.handoffUntil;
            batch.handoffUntil = SystemClock.uptimeMillis() + EDITOR_HANDOFF_MS;
            try {
                accepted = owner.asiInsert(live, image, fks.a(live.location));
            } finally {
                batch.committing = false;
                if (!accepted) batch.handoffUntil = previousDeadline;
            }
        }
        if (owner.asiBatch != batch) return;
        batch.queue.removeFirst();
        if (accepted || !retained) {
            batch.used.add(image.j());
            if (accepted) {
                qou preferences = qou.I(getContext());
                long timestamp = batch.anchor.asiTimestamp();
                if (preferences.m(LAST_PASTED, 0) < timestamp) preferences.s(LAST_PASTED, timestamp);
            }
            // Several suggestion surfaces can coexist. Update the in-place buttons
            // and render any replacement surface from the same consumed set.
            live.syncUsed();
            for (View view : new ArrayList<>(owner.t.keySet())) {
                if (view instanceof ImageTrail && view != live) {
                    ImageTrail trail = (ImageTrail) view;
                    if (batch.matches(trail.latest)) trail.syncUsed();
                }
            }
        }
        live.finishIfEmpty();
        live.start(batch);
    }

    @Override protected void onMeasure(int width, int height) {
        // Preserve the native label, dropping the oldest tile first on narrow layouts.
        primary.measure(MeasureSpec.UNSPECIFIED, getChildMeasureSpec(height, 0, primary.getLayoutParams().height));
        int available = MeasureSpec.getMode(width) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE
            : Math.max(0, MeasureSpec.getSize(width) - (primary.getVisibility() == GONE ? 0 : primary.getMeasuredWidth()));
        for (int i = 1; i < getChildCount(); i++) {
            View tile = getChildAt(i);
            boolean fits = available >= tile.getLayoutParams().width;
            tile.setVisibility(fits ? VISIBLE : GONE);
            if (fits) available -= tile.getLayoutParams().width;
        }
        super.onMeasure(width, height);
    }
}
