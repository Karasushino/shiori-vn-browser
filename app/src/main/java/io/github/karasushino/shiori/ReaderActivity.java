package io.github.karasushino.shiori;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.UiModeManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Full screen WebView with a D-pad driven cursor. */
public class ReaderActivity extends Activity {
    private static final long HOLD_BACK_MS = 600;
    private static final float[] SPEEDS = {0.6f, 1f, 1.6f};
    private static final String[] SPEED_NAMES = {"slow", "normal", "fast"};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private FrameLayout root;
    private WebView web;
    private CursorView cursor;
    private View fullscreenView;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private AlertDialog menu;
    private boolean tv;
    private long pressTime;          // non-zero while OK is held
    private long moveStart;
    private boolean backLongHandled;
    private long lastBackTap;

    private final Runnable holdBack = () -> {
        backLongHandled = true;
        showMenu();
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        UiModeManager modes = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        tv = modes.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        web = new WebView(this);
        cursor = new CursorView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        root.addView(cursor, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);      // localStorage: where saves usually live
        s.setDatabaseEnabled(true);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setUseWideViewPort(true);
        s.setLoadWithOverviewMode(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        CookieManager.getInstance().setAcceptCookie(true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String scheme = request.getUrl().getScheme();
                return !("http".equals(scheme) || "https".equals(scheme));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                fullscreenView = view;
                fullscreenCallback = callback;
                root.addView(view, 1, new FrameLayout.LayoutParams(-1, -1));
            }

            @Override
            public void onHideCustomView() {
                if (fullscreenView == null) return;
                root.removeView(fullscreenView);
                fullscreenView = null;
                fullscreenCallback.onCustomViewHidden();
            }
        });

        root.post(() -> {
            cursor.moveTo(root.getWidth() / 2f, root.getHeight() / 2f);
            cursor.show(tv);
        });
        web.requestFocus();
        web.loadUrl(getIntent().getStringExtra("url"));
        Toast.makeText(this, tv ? "Hold Back for the menu" : "Press Back for the menu",
                Toast.LENGTH_SHORT).show();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;

        if (code == KeyEvent.KEYCODE_BACK) {
            handleBack(event, down);
            return true;
        }
        if (code == KeyEvent.KEYCODE_MENU) {
            if (!down) showMenu();
            return true;
        }
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) move(0, -1, event.getRepeatCount());
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) move(0, 1, event.getRepeatCount());
                return true;
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down) move(-1, 0, event.getRepeatCount());
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down) move(1, 0, event.getRepeatCount());
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_BUTTON_A:
                if (down && event.getRepeatCount() == 0) press();
                else if (!down) release();
                return true;
            case KeyEvent.KEYCODE_CHANNEL_UP:
            case KeyEvent.KEYCODE_PAGE_UP:
                if (down) wheel(1);
                return true;
            case KeyEvent.KEYCODE_CHANNEL_DOWN:
            case KeyEvent.KEYCODE_PAGE_DOWN:
                if (down) wheel(-1);
                return true;
            default:
                return super.dispatchKeyEvent(event);
        }
    }

    private void handleBack(KeyEvent event, boolean down) {
        if (down) {
            if (event.getRepeatCount() == 0) {
                backLongHandled = false;
                if (tv) handler.postDelayed(holdBack, HOLD_BACK_MS);
            }
            return;
        }
        handler.removeCallbacks(holdBack);
        if (backLongHandled || event.isCanceled()) return;
        long now = SystemClock.uptimeMillis();
        // Phones open the menu at once. Some TV remotes can't hold, so double tap works too.
        if (!tv || now - lastBackTap < 500) {
            showMenu();
        } else {
            Toast.makeText(this, "Hold Back for the menu", Toast.LENGTH_SHORT).show();
        }
        lastBackTap = now;
    }

    private void move(int dx, int dy, int repeat) {
        long now = SystemClock.uptimeMillis();
        if (repeat == 0) moveStart = now;
        float density = getResources().getDisplayMetrics().density;
        float speed = SPEEDS[speedIndex()];
        // Small first step for precision, then accelerate while held.
        float step = (8 + Math.min(now - moveStart, 1200) / 30f) * density * speed;
        float x = Math.max(0, Math.min(root.getWidth() - 1, cursor.x + dx * step));
        float y = Math.max(0, Math.min(root.getHeight() - 1, cursor.y + dy * step));
        cursor.show(true);
        cursor.moveTo(x, y);
        if (pressTime != 0) touch(MotionEvent.ACTION_MOVE);   // drag sliders
        else mouse(MotionEvent.ACTION_HOVER_MOVE, 0);         // menu hover effects
    }

    private void press() {
        cursor.show(true);
        pressTime = SystemClock.uptimeMillis();
        touch(MotionEvent.ACTION_DOWN);
    }

    private void release() {
        if (pressTime == 0) return;
        touch(MotionEvent.ACTION_UP);
        pressTime = 0;
    }

    private View target() {
        return fullscreenView != null ? fullscreenView : web;
    }

    private void touch(int action) {
        MotionEvent e = MotionEvent.obtain(pressTime, SystemClock.uptimeMillis(), action,
                cursor.x, cursor.y, 0);
        e.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        target().dispatchTouchEvent(e);
        e.recycle();
    }

    private void wheel(int direction) {
        mouse(MotionEvent.ACTION_SCROLL, direction);
    }

    private void mouse(int action, float scroll) {
        MotionEvent.PointerProperties p = new MotionEvent.PointerProperties();
        p.id = 0;
        p.toolType = MotionEvent.TOOL_TYPE_MOUSE;
        MotionEvent.PointerCoords c = new MotionEvent.PointerCoords();
        c.x = cursor.x;
        c.y = cursor.y;
        c.setAxisValue(MotionEvent.AXIS_VSCROLL, scroll);
        long now = SystemClock.uptimeMillis();
        MotionEvent e = MotionEvent.obtain(now, now, action, 1,
                new MotionEvent.PointerProperties[]{p}, new MotionEvent.PointerCoords[]{c},
                0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0);
        target().dispatchGenericMotionEvent(e);
        e.recycle();
    }

    private int speedIndex() {
        return getSharedPreferences("settings", MODE_PRIVATE).getInt("speed", 1);
    }

    private void showMenu() {
        if (isFinishing() || (menu != null && menu.isShowing())) return;
        release();
        List<String> items = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        items.add("Resume");
        actions.add(() -> { });
        items.add("Reload page");
        actions.add(web::reload);
        if (Build.VERSION.SDK_INT >= 26) {
            items.add("Use this screen as cover");
            // Wait for the dialog to close so it isn't in the picture.
            actions.add(() -> handler.postDelayed(this::captureCover, 350));
        }
        items.add("Cursor speed: " + SPEED_NAMES[speedIndex()]);
        actions.add(() -> getSharedPreferences("settings", MODE_PRIVATE).edit()
                .putInt("speed", (speedIndex() + 1) % SPEEDS.length).apply());
        items.add("Back to shelf");
        actions.add(this::finish);
        menu = new AlertDialog.Builder(this)
                .setTitle("栞  Paused")
                .setItems(items.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setOnDismissListener(d -> immersive())
                .show();
    }

    private void captureCover() {
        if (Build.VERSION.SDK_INT < 26 || isFinishing() || root.getWidth() == 0) return;
        Bitmap shot = Bitmap.createBitmap(480, Math.max(1, 480 * root.getHeight() / root.getWidth()),
                Bitmap.Config.ARGB_8888);
        boolean wasShown = cursor.shown;
        cursor.show(false);
        handler.postDelayed(() -> PixelCopy.request(getWindow(), shot, result -> {
            cursor.show(wasShown);
            boolean saved = false;
            if (result == PixelCopy.SUCCESS) {
                String id = getIntent().getStringExtra("id");
                try (OutputStream out = new FileOutputStream(new Library(this).coverFile(id))) {
                    saved = shot.compress(Bitmap.CompressFormat.JPEG, 85, out);
                } catch (IOException ignored) {
                    saved = false;
                }
            }
            Toast.makeText(this, saved ? "Cover saved" : "Couldn't capture the screen",
                    Toast.LENGTH_SHORT).show();
        }, handler), 100);
    }

    @SuppressWarnings("deprecation")
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (focused) immersive();
        else {
            handler.removeCallbacks(holdBack);
            release();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        web.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    protected void onResume() {
        super.onResume();
        web.onResume();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (menu != null) menu.dismiss();
        root.removeView(web);
        web.destroy();
        super.onDestroy();
    }
}
