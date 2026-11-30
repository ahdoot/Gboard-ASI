package local.gboard.asi;

import android.content.Context;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/** A compact copy of the keyboard's blue chip, anchored to the detached microphone. */
final class FloatingCaption extends TextView {
    private String status = "", words = "";
    private boolean returnRequested;

    FloatingCaption(Context context, TextView chip, String initialWords) {
        super(context);
        Drawable background = chip.getBackground();
        if (background != null && background.getConstantState() != null)
            setBackground(background.getConstantState().newDrawable(getResources()).mutate());
        setTextColor(chip.getTextColors());
        setTextSize(TypedValue.COMPLEX_UNIT_PX, chip.getTextSize());
        setTypeface(chip.getTypeface());
        setGravity(chip.getGravity());
        setPadding(chip.getPaddingLeft(), chip.getPaddingTop(), chip.getPaddingRight(), chip.getPaddingBottom());
        setSingleLine(true);
        setEllipsize(TextUtils.TruncateAt.START);
        setFocusable(false);
        words = initialWords.trim();
        status(chip.getText());
    }

    void status(CharSequence value) {
        String next = TextUtils.isEmpty(value) ? "Listening" : value.toString();
        // The keyboard chip's trailing Stop describes a different tap while detached.
        if (next.endsWith(" · Stop")) next = next.substring(0, next.length() - " · Stop".length());
        if (next.equals("Stop")) next = "Listening";
        if (status.equals(next)) return;
        status = next;
        render();
    }

    void heard(String speech) {
        if (speech.isEmpty()) return; // Empty finals confirm the latest partial.
        String next = SpokenPunctuation.format(speech).trim();
        if (next.isEmpty() || words.equals(next)) return;
        words = next;
        render();
    }

    void returnRequested() {
        returnRequested = true;
        render();
    }

    private void render() {
        // Long utterances elide at the start, keeping the newest words and current action visible.
        String label = status + (returnRequested ? " · Stop" : " · Return");
        setText(words.isEmpty() ? label : words + "  ·  " + label);
    }

    void place(WindowManager.LayoutParams p, Rect bounds, Rect mic, int chipHeight) {
        float density = getResources().getDisplayMetrics().density;
        int gap = Math.round(4 * density);
        int margin = Math.round(8 * density);
        int height = chipHeight > 0 ? chipHeight : Math.round(44 * density);
        boolean right = mic.centerX() >= bounds.centerX();
        int inset = Math.max(margin, right ? bounds.right - mic.right : mic.left - bounds.left);
        int maxWidth = Math.max(1, Math.min(Math.round(360 * density), bounds.width() - inset - margin));
        setMaxWidth(maxWidth);
        p.width = WindowManager.LayoutParams.WRAP_CONTENT;
        p.height = height;
        p.gravity = Gravity.TOP | (right ? Gravity.RIGHT : Gravity.LEFT);
        p.x = inset;
        int above = mic.top - bounds.top - height - gap;
        p.y = above >= margin ? above
                : Math.max(0, Math.min(mic.bottom - bounds.top + gap, bounds.height() - height - margin));
        p.setTitle("Gboard ASI dictation caption");
    }
}
