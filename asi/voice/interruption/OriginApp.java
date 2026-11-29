package local.gboard.asi;

import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.inputmethodservice.InputMethodService;
import android.os.Bundle;
import android.os.Process;
import android.os.UserHandle;
import android.view.Display;
import android.view.inputmethod.InputBinding;

/** The editor's app and Android profile, captured while the original editor is bound. */
final class OriginApp {
    final String packageName;
    private final UserHandle profile;

    OriginApp(InputMethodService ime, String packageName) {
        this.packageName = packageName;
        InputBinding binding = ime.getCurrentInputBinding();
        profile = binding == null || binding.getUid() < 0 ? null : UserHandle.getUserHandleForUid(binding.getUid());
    }

    boolean open(Context context, int displayId) {
        if (packageName == null || packageName.isEmpty() || profile == null) return false;
        try {
            Bundle options = null;
            if (displayId != Display.DEFAULT_DISPLAY && displayId != Display.INVALID_DISPLAY) {
                ActivityOptions placement = ActivityOptions.makeBasic();
                placement.setLaunchDisplayId(displayId);
                options = placement.toBundle();
            }
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setPackage(packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (profile.equals(Process.myUserHandle())) {
                // Target the existing app task. A package-scoped launcher intent also works
                // when package visibility prevents looking up the explicit front-door component.
                Intent front = context.getPackageManager().getLaunchIntentForPackage(packageName);
                context.startActivity(front == null ? launcher : front.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), options);
            } else {
                LauncherApps apps = context.getSystemService(LauncherApps.class);
                LauncherActivityInfo entry = apps == null ? null : apps.resolveActivity(launcher, profile);
                if (entry == null || !packageName.equals(entry.getComponentName().getPackageName())) return false;
                apps.startMainActivity(entry.getComponentName(), profile, null, options);
            }
            return true;
        } catch (RuntimeException unavailable) {
            // The app may no longer be installed, the work profile locked, or the display gone.
            return false;
        }
    }
}
