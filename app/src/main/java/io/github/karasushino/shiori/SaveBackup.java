package io.github.karasushino.shiori;

import android.app.AlertDialog;
import android.text.format.DateFormat;
import android.webkit.WebView;
import android.widget.Toast;

import org.json.JSONException;
import org.json.JSONObject;
import org.json.JSONTokener;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Copies a game's localStorage into the app's files (not the cache), so saves survive the web
 * engine throwing site data away. Two copies are kept: the latest and the one from before the
 * current session.
 *
 * A marker key in localStorage tells a normal start from a wiped one. An empty check would not
 * work, because games often write default settings as soon as they load.
 */
final class SaveBackup {
    private static final String MARKER = "__shiori_marker";

    private static final String INSPECT = "(function(){try{"
            + "if(navigator.storage&&navigator.storage.persist)navigator.storage.persist();"
            + "if(window.indexedDB&&indexedDB.databases)indexedDB.databases().then(function(d){"
            + "window.__shioriIdb=d.length});"
            + "return JSON.stringify({origin:location.origin,"
            + "marked:localStorage.getItem('" + MARKER + "')!==null})"
            + "}catch(e){return null}})()";

    static final String SNAPSHOT = "(function(){try{var d={},n=0;"
            + "for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);"
            + "if(k!=='" + MARKER + "'){d[k]=localStorage.getItem(k);n++}}"
            + "return JSON.stringify({origin:location.origin,count:n,data:d,"
            + "idb:window.__shioriIdb||0})}catch(e){return null}})()";

    private final ReaderActivity activity;
    private final WebView web;
    private final File dir;
    private String origin;          // non-null once it is safe to write backups
    private String lastWritten = "";
    private boolean rotated;
    private boolean warned;
    private AlertDialog prompt;
    boolean usesIndexedDb;

    SaveBackup(ReaderActivity activity, WebView web) {
        this.activity = activity;
        this.web = web;
        dir = new File(activity.getFilesDir(), "saves");
        dir.mkdirs();
    }

    /** Call when a page finishes loading. Offers a restore if the site's storage is gone. */
    void pageLoaded() {
        origin = null;
        web.evaluateJavascript(INSPECT, result -> {
            JSONObject page = parse(result);
            if (page == null || activity.isFinishing()) return;
            String site = page.optString("origin");
            if (!site.startsWith("http")) return;
            if (page.optBoolean("marked") || !file(site, "latest").exists()) {
                mark();
                origin = site;
            } else if (prompt == null || !prompt.isShowing()) {
                offer(site);
            }
        });
    }

    private void offer(String site) {
        prompt = new AlertDialog.Builder(activity)
                .setTitle("Restore your saves?")
                .setMessage("This game's storage is empty, but Shiori has a backup from "
                        + when(file(site, "latest")) + ".")
                .setCancelable(false)
                .setPositiveButton("Restore", (d, w) -> restore(site, file(site, "latest")))
                .setNegativeButton("Start fresh", (d, w) -> {
                    // Keep the old backup reachable from the menu.
                    file(site, "latest").renameTo(file(site, "previous"));
                    rotated = true;
                    mark();
                    origin = site;
                })
                .setOnDismissListener(d -> activity.immersive())
                .show();
    }

    private void mark() {
        web.evaluateJavascript("try{localStorage.setItem('" + MARKER + "','1')}catch(e){}", null);
    }

    /** Saves a copy if anything changed, then runs {@code done} (which may be null). */
    void snapshot(Runnable done) {
        if (origin == null) {
            if (done != null) done.run();
            return;
        }
        web.evaluateJavascript(SNAPSHOT, result -> {
            write(parse(result));
            if (done != null) done.run();
        });
    }

    private void write(JSONObject page) {
        if (page == null || origin == null || !origin.equals(page.optString("origin"))) return;
        usesIndexedDb = page.optInt("idb") > 0;
        // Never replace a real backup with nothing.
        if (page.optInt("count") == 0) return;
        String data = String.valueOf(page.optJSONObject("data"));
        if (data.equals(lastWritten)) return;
        File latest = file(origin, "latest");
        File temp = file(origin, "tmp");
        try {
            try (OutputStream out = new FileOutputStream(temp)) {
                out.write(data.getBytes(StandardCharsets.UTF_8));
            }
            if (!rotated && latest.exists()) latest.renameTo(file(origin, "previous"));
            rotated = true;
            if (!temp.renameTo(latest)) throw new IOException("Rename failed");
            lastWritten = data;
        } catch (IOException full) {
            temp.delete();
            if (!warned) {
                Toast.makeText(activity, "Couldn't back up saves. Is storage full?",
                        Toast.LENGTH_LONG).show();
            }
            warned = true;
        }
    }

    /** Lets the user pick an older copy from the menu. */
    void chooseRestore() {
        String site = origin;
        if (site == null) return;
        List<File> files = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (String name : new String[]{"latest", "previous"}) {
            File f = file(site, name);
            if (f.exists()) {
                files.add(f);
                labels.add((name.equals("latest") ? "Latest: " : "Earlier session: ") + when(f));
            }
        }
        if (files.isEmpty()) {
            Toast.makeText(activity, "No save backup for this game yet", Toast.LENGTH_SHORT).show();
            return;
        }
        new AlertDialog.Builder(activity)
                .setTitle("Replace current saves with")
                .setItems(labels.toArray(new String[0]), (d, which) -> restore(site, files.get(which)))
                .setNegativeButton("Cancel", null)
                .setOnDismissListener(d -> activity.immersive())
                .show();
    }

    private void restore(String site, File from) {
        String json;
        try {
            json = new JSONObject(read(from)).toString()
                    .replace("\u2028", "\\u2028").replace("\u2029", "\\u2029");
        } catch (IOException | JSONException damaged) {
            Toast.makeText(activity, "That backup can't be read", Toast.LENGTH_LONG).show();
            return;
        }
        origin = null;   // no snapshots until the page has reloaded
        lastWritten = "";
        web.evaluateJavascript("(function(d){if(location.origin!==" + JSONObject.quote(site) + ")return;"
                + "localStorage.clear();for(var k in d)localStorage.setItem(k,d[k]);"
                + "localStorage.setItem('" + MARKER + "','1')})(" + json + ")", r -> web.reload());
    }

    private File file(String site, String name) {
        try {
            return new File(dir, URLEncoder.encode(site, "UTF-8") + "." + name);
        } catch (IOException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private String when(File f) {
        return DateFormat.getMediumDateFormat(activity).format(f.lastModified()) + " "
                + DateFormat.getTimeFormat(activity).format(f.lastModified());
    }

    private static String read(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    /** evaluateJavascript wraps a returned string in JSON quotes; undo both layers. */
    private static JSONObject parse(String result) {
        try {
            Object value = new JSONTokener(result).nextValue();
            return value instanceof String ? new JSONObject((String) value) : null;
        } catch (JSONException bad) {
            return null;
        }
    }
}
