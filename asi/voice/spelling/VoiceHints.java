package local.gboard.asi;

import android.content.Intent;
import android.os.Build;
import android.speech.RecognizerIntent;

public final class VoiceHints {
    private VoiceHints() {}

    public static void apply(Intent request) {
        if (Build.VERSION.SDK_INT >= 33)
            request.putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, VoiceSpellings.hints());
    }
}
