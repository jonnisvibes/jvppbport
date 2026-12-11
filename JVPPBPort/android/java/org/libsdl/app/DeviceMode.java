package org.libsdl.app;

import android.app.Activity;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.util.Log;
import android.view.Display;

public final class DeviceMode {
    static int second = -1;

    public static boolean active() {
        return second >= 0;
    }

    static boolean fits(Display d, int width, int height) {
        if (d == null || !d.isValid()) return false;
        Display.Mode m = d.getMode();
        int a = m.getPhysicalWidth(), b = m.getPhysicalHeight();
        return Math.max(a, b) == width && Math.min(a, b) == height;
    }

    public static boolean select(Activity activity) {
        second = -1;
        if (Build.VERSION.SDK_INT >= 30
                && "Retroid Pocket Duo".equalsIgnoreCase(Build.MODEL.trim())) {
            DisplayManager manager = activity.getSystemService(DisplayManager.class);
            Display top = activity.getWindowManager().getDefaultDisplay();
            if (manager != null
                    && top != null
                    && top.getDisplayId() == Display.DEFAULT_DISPLAY
                    && fits(top, 1920, 1080)) {
                for (Display d :
                        manager.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION)) {
                    if (d.getDisplayId() != Display.DEFAULT_DISPLAY
                            && fits(d, 1280, 960)
                            && d.getState() != Display.STATE_OFF
                            && d.getState() != Display.STATE_DOZE_SUSPEND) {
                        second = d.getDisplayId();
                        break;
                    }
                }
            }
        }
        Log.i("JVPPBMode", active() ? "Pocket Duo, display " + second : "Original single display");
        return active();
    }
}
