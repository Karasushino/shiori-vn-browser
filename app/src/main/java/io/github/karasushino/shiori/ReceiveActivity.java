package io.github.karasushino.shiori;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Listens for shelf entries while, and only while, this screen is visible. */
public class ReceiveActivity extends Activity {
    static final int PORT = 8765;
    private ShelfServer server;
    private LinearLayout root;
    private TextView status;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        setContentView(root);
    }

    @Override
    protected void onStart() {
        super.onStart();
        root.removeAllViews();
        line("Add from your phone", 24, "#FF8FB1");
        try {
            server = new ShelfServer(PORT, this::receive);
        } catch (IOException failed) {
            line("Couldn't start listening. Go back and try again.", 16, "#F5EEFA");
            return;
        }
        List<String> addresses = addresses();
        if (addresses.isEmpty()) {
            line("Not connected to a network.", 16, "#F5EEFA");
        } else {
            line("On the same Wi-Fi, open this in your phone's browser,\n"
                    + "or use \"Send to TV\" in Shiori:", 16, "#A99BBD");
            for (String address : addresses) {
                line(address + ":" + server.port(), 28, "#F5EEFA");
            }
            line("PIN  " + server.pin, 36, "#FF8FB1");
        }
        status = line("Press Back when you're done", 14, "#A99BBD");
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (server != null) server.stop();
        server = null;
    }

    /** Runs on the server thread. */
    private int receive(Map<String, String> form) {
        List<Library.Entry> incoming = new ArrayList<>();
        String shelf = form.get("shelf");
        try {
            if (shelf == null) {
                add(incoming, form.get("url"), form.get("title"), form.get("cover"));
            } else {
                JSONArray array = new JSONArray(shelf);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject o = array.getJSONObject(i);
                    add(incoming, o.optString("url"), o.optString("title"), o.optString("cover"));
                }
            }
        } catch (JSONException malformed) {
            return 0;
        }
        if (incoming.isEmpty()) return 0;
        // The library is only ever written from the UI thread.
        runOnUiThread(() -> {
            new Library(this).merge(incoming);
            status.setText("Received " + incoming.size() + ". Press Back to see your shelf.");
        });
        return incoming.size();
    }

    private void add(List<Library.Entry> list, String url, String title, String cover) {
        Library.Entry e = new Library.Entry();
        e.url = Library.webAddress(url);
        if (e.url == null) return;
        e.title = title == null ? "" : title.trim();
        String coverUrl = Library.webAddress(cover);
        e.cover = coverUrl == null ? "" : coverUrl;
        list.add(e);
    }

    private static List<String> addresses() {
        List<String> found = new ArrayList<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) {
                        found.add(a.getHostAddress());
                    }
                }
            }
        } catch (SocketException ignored) {
            // Reported as "not connected".
        }
        return found;
    }

    private TextView line(String value, int sp, String color) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(Color.parseColor(color));
        t.setGravity(Gravity.CENTER);
        t.setPadding(24, 10, 24, 10);
        root.addView(t);
        return t;
    }
}
