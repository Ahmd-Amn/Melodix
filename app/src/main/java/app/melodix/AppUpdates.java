package app.melodix;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.Settings;
import android.widget.Toast;

import androidx.core.content.FileProvider;
import androidx.core.content.pm.PackageInfoCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;

final class AppUpdates {
    private static final String REPO = "Ahmd-Amn/Melodix";
    private static final String LATEST = "https://api.github.com/repos/" + REPO + "/releases/latest";
    private static final long MAX_BYTES = 150L * 1024 * 1024;
    private final Activity activity;
    private final ExecutorService workers;
    private final OkHttpClient http = new OkHttpClient.Builder().followSslRedirects(false)
            .callTimeout(5, TimeUnit.MINUTES).build();
    private long nextCheck;
    private boolean foreground;
    private boolean busy;
    private boolean checking;
    private boolean reportCheck;
    private boolean waitingForPermission;
    private Release offer;
    private File ready;

    private record Release(String version, String url, long size) {}

    AppUpdates(Activity activity, ExecutorService workers) {
        this.activity = activity;
        this.workers = workers;
    }

    void pause() { foreground = false; }

    void resume() {
        foreground = true;
        if (waitingForPermission) {
            waitingForPermission = false;
            if (!activity.getPackageManager().canRequestPackageInstalls()) {
                message("Update not installed. Allow Melodix to install updates to continue.");
                ready = null;
            }
        }
        if (offer != null || ready != null) {
            present();
            return;
        }
        if (busy || SystemClock.elapsedRealtime() < nextCheck) return;
        startCheck();
    }

    void checkNow() {
        if (offer != null || ready != null) {
            present();
            return;
        }
        if (busy && !checking) {
            message("An update is downloading.");
            return;
        }
        reportCheck = true;
        message("Checking for updates…");
        if (!checking) startCheck();
    }

    private void startCheck() {
        nextCheck = SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(15);
        checking = busy = true;
        workers.execute(() -> {
            Release found = null;
            String status = "No update available.";
            try {
                found = latest();
            } catch (Exception ignored) {
                status = "Couldn’t check for updates. Please try again.";
            }
            Release result = found;
            String outcome = status;
            activity.runOnUiThread(() -> {
                checking = busy = false;
                boolean manual = reportCheck;
                reportCheck = false;
                offer = result;
                if (manual && result == null && foreground && !activity.isDestroyed() && !activity.isFinishing()) {
                    message(outcome);
                }
                present();
            });
        });
    }

    private PackageInfo installed() throws PackageManager.NameNotFoundException {
        return activity.getPackageManager().getPackageInfo(activity.getPackageName(), 0);
    }

    private Release latest() throws Exception {
        var request = new Request.Builder().url(LATEST).header("Accept", "application/vnd.github+json").build();
        try (var response = http.newCall(request).execute()) {
            if (response.code() == 404) return null;
            if (!response.isSuccessful() || response.body() == null) throw new IOException("Release lookup failed");
            var release = new JSONObject(response.body().string());
            String tag = release.optString("tag_name");
            if (release.optBoolean("draft") || release.optBoolean("prerelease")
                    || !ReleaseVersion.isNewer(tag, installed().versionName)) return null;
            String url = "https://github.com/" + REPO + "/releases/download/" + tag + "/Melodix.apk";
            JSONArray assets = release.getJSONArray("assets");
            for (int i = 0; i < assets.length(); i++) {
                var asset = assets.getJSONObject(i);
                long size = asset.optLong("size");
                if (url.equals(asset.optString("browser_download_url")) && size > 0 && size <= MAX_BYTES)
                    return new Release(tag.startsWith("v") ? tag.substring(1) : tag, url, size);
            }
            throw new IOException("Release APK unavailable");
        }
    }

    private void present() {
        if (!foreground || activity.isFinishing() || activity.isDestroyed()) return;
        if (ready != null) {
            try {
                if (!activity.getPackageManager().canRequestPackageInstalls()) {
                    waitingForPermission = true;
                    activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:" + activity.getPackageName())));
                    return;
                }
                Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", ready);
                activity.startActivity(new Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, "application/vnd.android.package-archive")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (RuntimeException unavailable) {
                waitingForPermission = false;
                message("Could not open the Android installer.");
            }
            ready = null;
        } else if (offer != null) {
            Release release = offer;
            offer = null;
            new AlertDialog.Builder(activity).setTitle("Melodix " + release.version + " is available")
                    .setMessage("Download and install the new version?")
                    .setNegativeButton("Not now", null)
                    .setPositiveButton("Update", (dialog, which) -> download(release)).show();
        }
    }

    private void download(Release release) {
        busy = true;
        message("Downloading Melodix " + release.version + "…");
        workers.execute(() -> {
            File apk = null;
            boolean verified = false;
            try (var response = http.newCall(new Request.Builder().url(release.url).build()).execute()) {
                if (!response.isSuccessful() || response.body() == null) throw new IOException();
                File directory = new File(activity.getCacheDir(), "updates");
                if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException();
                apk = File.createTempFile("melodix-", ".apk", directory);
                try (var input = response.body().byteStream(); var output = new FileOutputStream(apk)) {
                    byte[] buffer = new byte[32768];
                    long written = 0;
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        written += count;
                        if (written > release.size) throw new IOException();
                        output.write(buffer, 0, count);
                    }
                    if (written != release.size) throw new IOException();
                }
                PackageInfo archive = activity.getPackageManager().getPackageArchiveInfo(apk.getPath(), 0);
                verified = archive != null && activity.getPackageName().equals(archive.packageName)
                        && release.version.equals(archive.versionName)
                        && PackageInfoCompat.getLongVersionCode(archive) > PackageInfoCompat.getLongVersionCode(installed());
                // Android's installer checks the signing identity before replacing the installed app.
            } catch (Exception ignored) {
                // Report an actionable failure below, never launch a partial download.
            }
            if (!verified && apk != null) apk.delete();
            File result = verified ? apk : null;
            activity.runOnUiThread(() -> {
                busy = false;
                if (activity.isDestroyed() || activity.isFinishing()) return;
                ready = result;
                if (ready != null) present();
                else {
                    nextCheck = 0;
                    message("Could not update Melodix. Reopen the app to retry.");
                }
            });
        });
    }

    private void message(String text) {
        Toast.makeText(activity, text, Toast.LENGTH_LONG).show();
    }
}
