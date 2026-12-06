package local.gboard.asi;

import android.view.inputmethod.ExtractedText;

final class InitialCursor {
    private InitialCursor() {}

    /** Null leaves the existing getTextBeforeCursor fallback in place. */
    static Integer preceding(ExtractedText field) {
        if (field == null || field.text == null || field.partialStartOffset >= 0
                || field.startOffset < 0) return null;
        int anchor = Math.min(field.selectionStart, field.selectionEnd);
        if (anchor < 0 || Math.max(field.selectionStart, field.selectionEnd) > field.text.length())
            return null;
        if (anchor == 0) return field.startOffset == 0 ? Integer.valueOf(-1) : null;
        int codePoint = Character.codePointBefore(field.text, anchor);
        if (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)
            return null;
        return codePoint;
    }
}
