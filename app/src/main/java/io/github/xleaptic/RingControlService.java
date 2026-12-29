package io.github.xleaptic;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Toast;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import io.github.xleaptic.GestureActions.Action;

public final class RingControlService extends AccessibilityService {
    private static final String TAG = "Xleaptic";
    private static final long[] OVERLAY_RETRY_MS = { 250L, 750L, 1500L };
    private static final long PACKAGE_CACHE_MS = 800L;
    private static final long TAP_DURATION_MS = 65L;
    /** 比原来的 150ms 更接近真人滑屏，降低瞬时 fling 速度，视频页切换更稳。 */
    private static final long SWIPE_DURATION_MS = 220L;
    private static final CopyOnWriteArrayList<Runnable> FOREGROUND_LISTENERS = new CopyOnWriteArrayList<>();

    /** Lightweight listener notified when the foreground app package changes (gesture page refresh). */
    static void addForegroundListener(Runnable listener) {
        if (listener != null && !FOREGROUND_LISTENERS.contains(listener)) FOREGROUND_LISTENERS.add(listener);
    }

    static void removeForegroundListener(Runnable listener) {
        if (listener != null) FOREGROUND_LISTENERS.remove(listener);
    }

    private static void notifyForegroundListeners() {
        for (Runnable listener : FOREGROUND_LISTENERS) {
            try {
                listener.run();
            } catch (RuntimeException ignored) {}
        }
    }
    private RingSession session;
    private volatile String cachedPackage;
    private volatile long cachedAt;
    private boolean swipeInFlight;
    private int swipeGeneration;
    private final Handler main = new Handler(Looper.getMainLooper());
    private View keepAliveOverlay;
    private int overlayAttempt;

    @Override protected void onServiceConnected() {
        if (Build.VERSION.SDK_INT >= 33) setCacheEnabled(false);
        session = RingSession.get(this);
        session.attach(this);
        // GKD 同款 1x1 透明无障碍悬浮窗：给进程一个可见窗口，降低 HyperOS 息屏冻结/清理概率。
        attachKeepAliveOverlay();
    }

    private void attachKeepAliveOverlay() {
        if (keepAliveOverlay != null) return;
        WindowManager wm = getSystemService(WindowManager.class);
        if (wm == null) return;
        View view = new View(this);
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.alpha = 0f;
        try {
            wm.addView(view, params);
            keepAliveOverlay = view;
            overlayAttempt = 0;
            Log.i(TAG, "accessibility keepalive overlay attached");
        } catch (RuntimeException e) {
            Log.w(TAG, "accessibility keepalive overlay attach failed", e);
            if (overlayAttempt < OVERLAY_RETRY_MS.length) {
                long delay = OVERLAY_RETRY_MS[overlayAttempt++];
                main.postDelayed(() -> {
                    if (session != null) attachKeepAliveOverlay();
                }, delay);
            }
        }
    }

    private void removeKeepAliveOverlay() {
        main.removeCallbacksAndMessages(null);
        if (keepAliveOverlay == null) return;
        View view = keepAliveOverlay;
        keepAliveOverlay = null;
        try {
            WindowManager wm = getSystemService(WindowManager.class);
            if (wm != null) wm.removeViewImmediate(view);
        } catch (RuntimeException e) {
            Log.w(TAG, "accessibility keepalive overlay remove failed", e);
        }
    }

    @Override public boolean onUnbind(Intent intent) {
        removeKeepAliveOverlay();
        if (session != null) session.detach(this);
        return super.onUnbind(intent);
    }

    @Override public void onDestroy() {
        removeKeepAliveOverlay();
        if (session != null) session.detach(this);
        super.onDestroy();
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event == null) return;
        int type = event.getEventType();
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && type != AccessibilityEvent.TYPE_WINDOWS_CHANGED) return;
        CharSequence name = event.getPackageName();
        if (name != null) rememberPackage(name.toString());
        else invalidateForegroundCache();
    }

    private void rememberPackage(String pkg) {
        if (pkg == null || pkg.isEmpty() || isOverlayPackage(pkg)) return;
        boolean changed = !pkg.equals(cachedPackage);
        cachedPackage = pkg;
        cachedAt = SystemClock.uptimeMillis();
        if (changed) notifyForegroundListeners();
    }

    void invalidateForegroundCache() {
        cachedAt = 0;
    }

    /** 通过手势打开应用后立即写入前台提示，避免窗口事件延迟导致仍按旧 App 判定场景。 */
    void noteLaunchedPackage(String pkg) {
        rememberPackage(pkg);
    }

    @Override public void onInterrupt() {}

    void openApp(Intent launch) {
        if (unlocked() && focusedApp(null, null)) {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            String pkg = launch.getPackage();
            if (pkg != null) rememberPackage(pkg);
            else invalidateForegroundCache();
        }
    }

    void touch(Action action, String camera, int x, int y) {
        performTouch(action, camera, x, y);
    }

    boolean isUnlocked() { return unlocked(); }

    boolean tapCenter() { return performTouch(Action.TAP, null, 50, 50); }

    boolean swipeScreen(boolean up) { return performTouch(up ? Action.SWIPE_UP : Action.SWIPE_DOWN, null, 50, 50); }

    boolean doubleTapCenter() {
        if (!tapCenter()) return false;
        main.postDelayed(this::tapCenter, 120);
        return true;
    }

    /** 当前前台窗口包名（优先使用无障碍事件缓存；缓存过期或平板事件缺失时主动查询当前焦点窗口）。 */
    String currentPackage() {
        long now = SystemClock.uptimeMillis();
        String cached = cachedPackage;
        if (cached != null && now - cachedAt <= PACKAGE_CACHE_MS) return cached;
        String fresh = queryForegroundPackage();
        if (fresh != null && !fresh.isEmpty()) {
            rememberPackage(fresh);
            return fresh;
        }
        return cached;
    }

    @SuppressWarnings("deprecation")
    private String queryForegroundPackage() {
        // 优先按 Z-order 遍历当前应用窗口：平板/多窗口/HyperOS 上比只依赖 getRootInActiveWindow 更可靠。
        List<AccessibilityWindowInfo> windows = getWindows();
        String focused = null, active = null, first = null;
        if (windows != null) {
            try {
                for (AccessibilityWindowInfo window : windows) {
                    if (window == null || window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                    AccessibilityNodeInfo node = Build.VERSION.SDK_INT >= 33 ? window.getRoot(0) : window.getRoot();
                    if (node == null) continue;
                    String pkg;
                    try {
                        CharSequence name = node.getPackageName();
                        pkg = name == null ? null : name.toString();
                    } finally {
                        node.recycle();
                    }
                    if (pkg == null || pkg.isEmpty() || isOverlayPackage(pkg)) continue;
                    if (window.isFocused()) {
                        focused = pkg;
                        break;
                    }
                    if (window.isActive() && active == null) active = pkg;
                    if (first == null) first = pkg;
                }
            } finally {
                for (AccessibilityWindowInfo window : windows) if (window != null) window.recycle();
            }
        }
        if (focused != null) return focused;
        if (active != null) return active;
        if (first != null) return first;
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) {
            try {
                CharSequence name = root.getPackageName();
                if (name != null && !isOverlayPackage(name.toString())) return name.toString();
            } finally {
                root.recycle();
            }
        }
        return null;
    }

    private static boolean isOverlayPackage(String pkg) {
        return pkg.equals("android") || pkg.endsWith(".systemui")
                || pkg.endsWith(".permissioncontroller") || pkg.endsWith(".packageinstaller");
    }

    @SuppressWarnings("deprecation") // This is an input display, not a layout inside an activity window.
    boolean performTouch(Action action, String camera, int x, int y) {
        if (!unlocked() || (action == Action.SHUTTER && camera == null)) return false;
        Display display = getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY);
        if (display == null) return false;
        Point size = new Point();
        display.getRealSize(size);
        int startX = x, endX = x, startY = y, endY = y;
        switch (action) {
            case SWIPE_UP: startX = endX = 50; startY = 75; endY = 25; break;
            case SWIPE_DOWN: startX = endX = 50; startY = 25; endY = 75; break;
            case SWIPE_LEFT: startY = endY = 50; startX = 75; endX = 25; break;
            case SWIPE_RIGHT: startY = endY = 50; startX = 25; endX = 75; break;
            default: break;
        }
        startX = (size.x - 1) * startX / 100;
        endX = (size.x - 1) * endX / 100;
        startY = (size.y - 1) * startY / 100;
        endY = (size.y - 1) * endY / 100;
        Rect area = new Rect(Math.min(startX, endX), Math.min(startY, endY),
                Math.max(startX, endX) + 1, Math.max(startY, endY) + 1);
        if (!focusedApp(area, action == Action.SHUTTER ? camera : null)) return false;

        boolean swipe = action == Action.SWIPE_UP || action == Action.SWIPE_DOWN
                || action == Action.SWIPE_LEFT || action == Action.SWIPE_RIGHT;
        if (swipe && swipeInFlight) {
            // 上一次滑屏尚未完成时忽略重叠滑屏，避免视频页动画被打断产生顿挫；返回 true 防止误触发媒体键兜底。
            Log.i(TAG, "ignore overlapping swipe " + action);
            return true;
        }
        Path path = new Path();
        path.moveTo(startX, startY);
        boolean tap = startX == endX && startY == endY;
        if (!tap) path.lineTo(endX, endY);
        GestureDescription.StrokeDescription stroke = new GestureDescription.StrokeDescription(
                path, 0, tap ? TAP_DURATION_MS : SWIPE_DURATION_MS);
        GestureResultCallback callback = null;
        int swipeGen = -1;
        if (swipe) swipeGen = ++swipeGeneration;
        final int generation = swipeGen;
        if (swipe) {
            swipeInFlight = true;
            callback = new GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gestureDescription) { finishSwipe(generation); }
                @Override public void onCancelled(GestureDescription gestureDescription) { finishSwipe(generation); }
            };
            main.postDelayed(() -> finishSwipe(generation), SWIPE_DURATION_MS + 400L);
        }
        if (!dispatchGesture(new GestureDescription.Builder().addStroke(stroke).build(), callback, null)) {
            if (swipe) finishSwipe(generation);
            Toast.makeText(this, "系统未接受戒指触控", Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void finishSwipe(int generation) {
        if (generation == swipeGeneration) swipeInFlight = false;
    }

    private boolean unlocked() {
        return getSystemService(PowerManager.class).isInteractive()
                && !getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    @SuppressWarnings("deprecation") // Window and node recycling still applies on older Android releases.
    private boolean focusedApp(Rect area, String requiredPackage) {
        List<AccessibilityWindowInfo> windows = getWindows();
        try {
            // No cached package: evaluate the current input focus and windows above it at dispatch time.
            Rect bounds = new Rect();
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() == AccessibilityWindowInfo.TYPE_INPUT_METHOD) return false;
            }
            for (AccessibilityWindowInfo window : windows) {
                window.getBoundsInScreen(bounds);
                if (!window.isFocused()) {
                    if (area != null && Rect.intersects(bounds, area)) return false;
                    continue;
                }
                if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || window.isInPictureInPictureMode()
                        || (area != null && !bounds.contains(area))) return false;
                AccessibilityNodeInfo root = Build.VERSION.SDK_INT >= 33 ? window.getRoot(0) : window.getRoot();
                if (root == null) return false;
                try {
                    CharSequence name = root.getPackageName();
                    if (name == null) return false;
                    String pkg = name.toString();
                    return (requiredPackage == null || requiredPackage.equals(pkg)) && !isProtectedPackage(pkg);
                } finally {
                    root.recycle();
                }
            }
            return false;
        } finally {
            for (AccessibilityWindowInfo window : windows) window.recycle();
        }
    }

    private static boolean isProtectedPackage(String pkg) {
        return pkg.equals("android") || pkg.equals("com.android.settings")
                || pkg.endsWith(".systemui") || pkg.endsWith(".permissioncontroller")
                || pkg.endsWith(".packageinstaller");
    }
}
