package uk.org.fancy.AndroidTvHomeKit;

import android.accessibilityservice.AccessibilityService;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.View;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

public final class HomeKitControlService extends AccessibilityService {
    private static volatile HomeKitControlService connected;
    private final Handler main = new Handler(Looper.getMainLooper());

    static boolean isAvailable() {
        return connected != null;
    }

    static boolean turnScreenOff() {
        HomeKitControlService service = connected;
        return service != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
            && service.performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN);
    }

    static void sendKey(int key) {
        HomeKitControlService service = connected;
        if (service == null) throw new IllegalStateException("Enable HomeKit Control in Accessibility");
        service.main.post(() -> service.handleKey(key));
    }

    private void handleKey(int key) {
        if (connected != this) return;
        switch (key) {
            case KeyEvent.KEYCODE_DPAD_UP: moveFocus(View.FOCUS_UP); break;
            case KeyEvent.KEYCODE_DPAD_DOWN: moveFocus(View.FOCUS_DOWN); break;
            case KeyEvent.KEYCODE_DPAD_LEFT: moveFocus(View.FOCUS_LEFT); break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: moveFocus(View.FOCUS_RIGHT); break;
            case KeyEvent.KEYCODE_DPAD_CENTER: clickFocused(); break;
            case KeyEvent.KEYCODE_BACK: performGlobalAction(GLOBAL_ACTION_BACK); break;
            case KeyEvent.KEYCODE_HOME: performGlobalAction(GLOBAL_ACTION_HOME); break;
            default:
                AudioManager audio = getSystemService(AudioManager.class);
                if (audio != null) {
                    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
                    audio.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
                }
        }
    }

    private AccessibilityNodeInfo focusedNode() {
        AccessibilityNodeInfo focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        return focused != null ? focused : findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY);
    }

    private void moveFocus(int direction) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            int action;
            switch (direction) {
                case View.FOCUS_UP: action = GLOBAL_ACTION_DPAD_UP; break;
                case View.FOCUS_DOWN: action = GLOBAL_ACTION_DPAD_DOWN; break;
                case View.FOCUS_LEFT: action = GLOBAL_ACTION_DPAD_LEFT; break;
                default: action = GLOBAL_ACTION_DPAD_RIGHT;
            }
            if (performGlobalAction(action)) return;
        }
        AccessibilityNodeInfo focused = focusedNode();
        if (focused == null) return;
        AccessibilityNodeInfo next = focused.focusSearch(direction);
        if (next != null) {
            next.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            next.recycle();
        }
        focused.recycle();
    }

    private void clickFocused() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && performGlobalAction(GLOBAL_ACTION_DPAD_CENTER)) return;
        AccessibilityNodeInfo node = focusedNode();
        while (node != null) {
            boolean clicked = node.isClickable() && node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            AccessibilityNodeInfo parent = clicked ? null : node.getParent();
            node.recycle();
            node = parent;
        }
    }

    @Override
    protected void onServiceConnected() {
        if (AndroidTvTelevision.isTcl()) connected = this;
    }

    @Override
    public void onDestroy() {
        if (connected == this) connected = null;
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {}
    @Override public void onInterrupt() {}
}
