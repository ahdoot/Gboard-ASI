package local.gboard.asi;

/** A bounded snapshot of the text around the cursor. All offsets are UTF-16, as in InputConnection. */
final class DraftWindow {
    static final int SIZE = 96;
    private String before, after, preview = "";
    private int offset;
    private boolean selected;

    DraftWindow(String left, String right, int start, boolean selected) {
        before = tail(left);
        after = head(right);
        offset = start;
        this.selected = selected;
    }

    void wrote(String formatted, boolean complete) {
        preview = formatted;
        selected = false;
        if (complete) {
            offset += preview.length();
            before = tail(before + preview);
            preview = "";
        }
    }

    boolean matches(int cursor, String left, String right) {
        return !selected && cursor == offset + preview.length()
                && tail(before + preview).equals(tail(left)) && after.equals(head(right));
    }

    private static String tail(String value) {
        return value.substring(Math.max(0, value.length() - SIZE));
    }

    private static String head(String value) {
        return value.substring(0, Math.min(SIZE, value.length()));
    }
}
