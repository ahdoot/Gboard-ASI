final class TypingControls {
    static boolean hide(String id) {
        if (id == null) return false;
        switch (id) {
            case "emojify_plus":
            case "emoticon":
            case "gif_search":
            case "smiley":
            case "sticker":
                return true;
            default:
                return false;
        }
    }

    static boolean hiddenPreference(String key) {
        return "show_emoji_switch_key".equals(key)
            || "pref_show_recent_emoji_in_symbol_keyboard".equals(key);
    }
}
