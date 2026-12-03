import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.AsyncTask;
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
import java.util.HashSet;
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
    private boolean pasting;

    public static View wrap(View chip, fks owner, fku latest, pvp location) {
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
        int token = ++generation;
        loading = new FutureTask<>(() -> { load(token); return null; });
        AsyncTask.THREAD_POOL_EXECUTOR.execute(loading);
    }

    @Override protected void onDetachedFromWindow() {
        ++generation;
        if (loading != null) loading.cancel(true);
        loading = null;
        pasting = false;
        if (getChildCount() > 1) removeViews(1, getChildCount() - 1);
        super.onDetachedFromWindow();
    }

    @Override public boolean performClick() {
        return primary.performClick();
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
                post(() -> { if (current(token)) addTile(image, bitmap, rank, token); });
            }
        } catch (RuntimeException unavailable) {
            // A locked or changing clipboard must never interrupt the original chip.
        }
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }

    private void addTile(fku image, Bitmap bitmap, int rank, int token) {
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
        target.setOnClickListener(v -> paste(v, image, token));
        addView(target, new LayoutParams(dp(38), LayoutParams.MATCH_PARENT));
    }

    private void paste(View tile, fku image, int token) {
        if (pasting || !current(token)) return;
        pasting = true;
        AsyncTask.THREAD_POOL_EXECUTOR.execute(() -> {
            boolean exists = false;
            try (Cursor row = query(" AND _id = ? AND uri = ? AND timestamp = ?",
                    Long.toString(image.d), image.j(), Long.toString(image.asiTimestamp()))) {
                exists = row != null && row.moveToFirst();
            } catch (RuntimeException unavailable) { /* The row may have been deleted. */ }
            final boolean retained = exists;
            post(() -> {
                if (!current(token)) return;
                pasting = false;
                if (retained && tile.isShown()) owner.f(tile, image, fks.a(location));
                else removeView(tile);
            });
        });
    }

    @Override protected void onMeasure(int width, int height) {
        // Preserve the native label, dropping the oldest tile first on narrow layouts.
        primary.measure(MeasureSpec.UNSPECIFIED, getChildMeasureSpec(height, 0, primary.getLayoutParams().height));
        int available = MeasureSpec.getMode(width) == MeasureSpec.UNSPECIFIED ? Integer.MAX_VALUE
            : Math.max(0, MeasureSpec.getSize(width) - primary.getMeasuredWidth());
        for (int i = 1; i < getChildCount(); i++) {
            View tile = getChildAt(i);
            boolean fits = available >= tile.getLayoutParams().width;
            tile.setVisibility(fits ? VISIBLE : GONE);
            if (fits) available -= tile.getLayoutParams().width;
        }
        super.onMeasure(width, height);
    }
}
