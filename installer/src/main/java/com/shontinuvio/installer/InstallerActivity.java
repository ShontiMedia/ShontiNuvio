package com.shontinuvio.installer;

import android.app.Activity;
import android.app.PendingIntent;
import android.app.UiModeManager;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.StatFs;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * ShontiNuvio installer: one screen, one big button. Downloads ShontiNuvio and streams it straight into a
 * PackageInstaller session (no copy on the TV's storage), the way an app store installs apps. Android 13+ then does
 * not mark ShontiNuvio as "installed from a file", so its accessibility service (the launcher's Home button) can be
 * turned on from the TV's settings.
 */
public class InstallerActivity extends Activity {

    static final String TV_PACKAGE = "com.shontinuvio.app";
    /** The phone app (phones and tablets): its own package, so it can sit next to the TV app. */
    static final String PHONE_PACKAGE = "com.shonti.nuvio.mobile";

    /**
     * Tablets and phones get the phone app (2026-12-21: on a tablet the TV app installed fine but only scrolls, it has
     * no touch UI). Chosen from the device on start, the start screen has a button to switch.
     */
    private boolean phoneMode;
    private boolean tvDevice;

    /**
     * Phone app sources from the flavor: PHONE_FEED_URL = the phone update feed (released builds only, newest first,
     * rewritten by shonti-mobile-promote.yml); PHONE_APK_URL = a fixed file ("%s" = ABI such as arm64-v8a), used
     * when there is no feed (test installer: the rolling test build).
     */
    private static final String PHONE_FEED_URL = BuildConfig.PHONE_FEED_URL;
    private static final String PHONE_APK_URL = BuildConfig.PHONE_APK_URL;

    /**
     * What this installer installs, from its flavor (installer/build.gradle.kts): the public build (the same file the
     * Downloader code opens), or for the test installer the latest test build. The first that answers is used.
     */
    private static final String[] APK_URLS = BuildConfig.APK_URLS;

    /** The same build made only for one processor family ("%s" = arm64 / arm32): about half the universal file. */
    private static final String ABI_APK_URL = BuildConfig.ABI_APK_URL;

    /**
     * Room the install needs beyond the APK itself: Android unpacks the native libraries (~105 MB) and compiles the
     * app code (~65 MB) next to it. Measured on autosync.399 (2026-12-21), rounded up.
     */
    private static final long INSTALL_EXTRA_BYTES = 250L * 1024 * 1024;
    /** Used when the server does not say how big the file is (the universal file is ~177 MB). */
    private static final long UNKNOWN_APK_BYTES = 180L * 1024 * 1024;

    private static final String TAG = "ShontiInstaller";
    /** Set once Android refused the profile next to the APK. Static: the result can arrive in a new activity. */
    private static volatile boolean skipDexMetadata;

    private static final String ACTION_INSTALL_RESULT = "com.shontinuvio.installer.INSTALL_RESULT";

    private TextView message;
    private ProgressBar progress;
    private Button primary;
    private Button secondary;
    /** Start screen only: switch between the TV app and the phone/tablet app. */
    private Button other;
    private static final int SCREEN_START = 0, SCREEN_PERMISSION = 1, SCREEN_WORKING = 2, SCREEN_DONE = 3, SCREEN_ERROR = 4;
    private volatile boolean busy;
    private int screen = SCREEN_START;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        tvDevice = isTvDevice();
        phoneMode = !tvDevice;
        setContentView(buildLayout());
        showStart();
        handleResult(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handleResult(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (busy) return;
        // Back from the TV's "install unknown apps" screen, or from uninstalling the old ShontiNuvio.
        if (screen == SCREEN_PERMISSION && canInstall()) {
            startInstall();
        } else if (screen == SCREEN_START) {
            showStart();
        }
    }

    // ---- screens ----

    private void showStart() {
        screen = SCREEN_START;
        progress.setVisibility(View.GONE);
        boolean installed = isTargetInstalled();
        other.setText(phoneMode ? R.string.switch_to_tv : R.string.switch_to_phone);
        other.setVisibility(View.VISIBLE);
        if (installed && installedFromFile()) {
            // Android 13+ keeps the "installed from a file" mark through updates, ours too: an update here would
            // not unblock the Home button. Removing comes first, so the big button is the removal.
            message.setText(R.string.intro_installed);
            primary.setText(R.string.uninstall);
            primary.setVisibility(View.VISIBLE);
            primary.setOnClickListener(v -> uninstallTarget());
            secondary.setText(R.string.update_keep);
            secondary.setVisibility(View.VISIBLE);
            secondary.setOnClickListener(v -> startInstall());
            primary.requestFocus();
            return;
        }
        if (phoneMode) {
            message.setText(installed ? R.string.intro_installed_ours_phone : R.string.intro_phone);
        } else {
            message.setText(installed ? R.string.intro_installed_ours : R.string.intro);
        }
        primary.setText(installed ? R.string.update : R.string.install);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> startInstall());
        if (installed) {
            secondary.setText(R.string.uninstall);
            secondary.setVisibility(View.VISIBLE);
            secondary.setOnClickListener(v -> uninstallTarget());
        } else {
            secondary.setVisibility(View.GONE);
        }
        primary.requestFocus();
    }

    private void showPermissionStep() {
        screen = SCREEN_PERMISSION;
        other.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        message.setText(R.string.permission_needed);
        primary.setText(R.string.open_permission);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> openPermissionScreen());
        secondary.setVisibility(View.GONE);
        primary.requestFocus();
    }

    private void showProgress(String text, int percent) {
        screen = SCREEN_WORKING;
        other.setVisibility(View.GONE);
        message.setText(text);
        progress.setVisibility(View.VISIBLE);
        progress.setIndeterminate(percent < 0);
        if (percent >= 0) progress.setProgress(percent);
        primary.setVisibility(View.GONE);
        secondary.setVisibility(View.GONE);
    }

    private void showDone() {
        busy = false;
        screen = SCREEN_DONE;
        other.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        message.setText(phoneMode ? R.string.done_phone : R.string.done);
        primary.setText(R.string.open_app);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> openTarget());
        secondary.setVisibility(View.GONE);
        primary.requestFocus();
    }

    private void showError(String detail) {
        busy = false;
        screen = SCREEN_ERROR;
        other.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        message.setText(getString(R.string.error, detail == null ? "" : detail));
        primary.setText(R.string.try_again);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> startInstall());
        secondary.setVisibility(View.GONE);
        primary.requestFocus();
    }

    // ---- install ----

    private boolean canInstall() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls();
    }

    private void openPermissionScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
                return;
            } catch (Exception ignored) {
            }
        }
        try {
            startActivity(new Intent(Settings.ACTION_SECURITY_SETTINGS));
        } catch (Exception ignored) {
            // Nothing to open: try anyway, the system asks for the permission itself when the install starts.
            busy = true;
            showProgress(getString(phoneMode ? R.string.downloading_phone : R.string.downloading, 0), 0);
            new Thread(this::downloadAndInstall, "shonti-install").start();
        }
    }

    private void startInstall() {
        if (busy) return;
        if (!canInstall()) {
            showPermissionStep();
            return;
        }
        busy = true;
        showProgress(getString(phoneMode ? R.string.downloading_phone : R.string.downloading, 0), 0);
        new Thread(this::downloadAndInstall, "shonti-install").start();
    }

    private void downloadAndInstall() {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        int sessionId = -1;
        boolean skippedDexMetadata = skipDexMetadata;
        try {
            HttpURLConnection connection = open();
            long total = connection.getContentLengthLong();

            // A full TV fails only at the very end, with Android's bare "App not installed" (2026-12-20 group
            // reports). Say it before the download instead, with the numbers.
            long need = (total > 0 ? total : UNKNOWN_APK_BYTES) + INSTALL_EXTRA_BYTES;
            long free = freeBytes();
            boolean skipCheck = skipSpaceCheck;
            skipSpaceCheck = false;
            if (!skipCheck && free >= 0 && free < need) {
                connection.disconnect();
                final long freeMb = free / (1024 * 1024), needMb = need / (1024 * 1024);
                runOnUiThread(() -> showNoSpace(freeMb, needMb));
                return;
            }

            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(target());
            if (total > 0) params.setSize(total);
            sessionId = installer.createSession(params);

            try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                try (InputStream in = connection.getInputStream();
                     OutputStream out = session.openWrite("base.apk", 0, total > 0 ? total : -1)) {
                    byte[] buffer = new byte[256 * 1024];
                    long done = 0;
                    int lastShown = -1;
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                        done += read;
                        final int shown = total > 0 ? (int) (done * 100 / total) : (int) (done / (1024 * 1024));
                        if (shown != lastShown) {
                            lastShown = shown;
                            final boolean known = total > 0;
                            runOnUiThread(() -> showProgress(
                                    getString(known
                                            ? (phoneMode ? R.string.downloading_phone : R.string.downloading)
                                            : (phoneMode ? R.string.downloading_unknown_phone : R.string.downloading_unknown),
                                            shown),
                                    known ? shown : -1));
                        }
                    }
                    session.fsync(out);
                } finally {
                    connection.disconnect();
                }

                runOnUiThread(() -> showProgress(getString(R.string.installing), -1));
                addDexMetadata(session);
                Intent result = new Intent(this, InstallerActivity.class).setAction(ACTION_INSTALL_RESULT);
                int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) flags |= PendingIntent.FLAG_MUTABLE;
                PendingIntent pending = PendingIntent.getActivity(this, sessionId, result, flags);
                session.commit(pending.getIntentSender());
            }
        } catch (Exception e) {
            if (sessionId != -1) {
                try {
                    installer.abandonSession(sessionId);
                } catch (Exception ignored) {
                }
            }
            if (skipDexMetadata && !skippedDexMetadata) {
                Log.w(TAG, "Dex metadata not added, installing without it", e);
                downloadAndInstall();
                return;
            }
            final String detail = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
            if (looksLikeNoSpace(detail)) {
                runOnUiThread(() -> showNoSpace(-1, -1));
            } else {
                runOnUiThread(() -> showError(detail));
            }
        }
    }

    /**
     * Adds the app's own speed-up profile to the install, as the in-app updater does. Best effort: without it the app
     * only starts slower until Android compiles it in the background.
     */
    private void addDexMetadata(PackageInstaller.Session session) throws IOException {
        // Install sessions accept dex metadata from Android 9.
        if (skipDexMetadata || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return;
        byte[] dm = null;
        try (InputStream apk = session.openRead("base.apk")) {
            if (apk instanceof FileInputStream) {
                dm = DexMetadata.read(((FileInputStream) apk).getChannel(), Build.VERSION.SDK_INT);
            }
        } catch (Exception e) {
            Log.w(TAG, "No dex metadata read from the APK", e);
        }
        if (dm == null) return;
        try (OutputStream out = session.openWrite("base.dm", 0, dm.length)) {
            out.write(dm);
            session.fsync(out);
        } catch (IOException e) {
            // A half-written .dm fails the whole install and can't be taken out of the session: start over without it.
            skipDexMetadata = true;
            throw e;
        }
    }

    private HttpURLConnection open() throws Exception {
        Exception last = null;
        for (String url : candidateUrls()) {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setInstanceFollowRedirects(true);
                c.setConnectTimeout(20000);
                c.setReadTimeout(60000);
                c.setRequestProperty("User-Agent", "ShontiNuvio-Installer");
                int code = c.getResponseCode();
                if (code == 200) return c;
                c.disconnect();
                last = new Exception("HTTP " + code);
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("no download link");
    }

    /** The file made for this TV's processor first, then the universal file(s) as before. */
    private List<String> candidateUrls() throws Exception {
        if (phoneMode) return phoneUrls();
        List<String> urls = new ArrayList<>();
        String abi = abiSuffix();
        if (abi != null && ABI_APK_URL != null && !ABI_APK_URL.isEmpty()) urls.add(String.format(ABI_APK_URL, abi));
        for (String url : APK_URLS) urls.add(url);
        return urls;
    }

    /**
     * arm64 or arm32 by the TV's preferred ABI (the first one Android lists, which is also what it would pick from
     * the universal file). Many Google TV boxes run a 32-bit system on a 64-bit chip and list only armeabi-v7a: they
     * get arm32. Anything else (x86 boxes, emulators) keeps the universal file.
     */
    private static String abiSuffix() {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis == null || abis.length == 0) return null;
        if ("arm64-v8a".equals(abis[0])) return "arm64";
        if ("armeabi-v7a".equals(abis[0]) || "armeabi".equals(abis[0])) return "arm32";
        return null;
    }

    /**
     * The phone app file for this device's processor, from the newest released phone build. Phone builds come per
     * processor only (arm64-v8a, armeabi-v7a). Many tablets run a 32-bit Android on a 64-bit chip and list only
     * armeabi-v7a: the 64-bit file then fails with "App not installed", so the order Android gives is what counts.
     */
    private static List<String> phoneUrls() throws Exception {
        String[] abis = Build.SUPPORTED_ABIS;
        List<String> urls = new ArrayList<>();
        if (PHONE_FEED_URL != null && !PHONE_FEED_URL.isEmpty()) {
            JSONArray feed = new JSONArray(fetchText(PHONE_FEED_URL));
            for (int i = 0; i < feed.length() && urls.isEmpty(); i++) {
                JSONObject release = feed.getJSONObject(i);
                if (release.optBoolean("draft") || !release.optString("tag_name").startsWith("mobile-v")) continue;
                JSONArray assets = release.optJSONArray("assets");
                if (assets == null) continue;
                for (String abi : abis) {
                    String want = "ShontiNuvio-Mobile-" + abi + ".apk";
                    for (int j = 0; j < assets.length(); j++) {
                        JSONObject a = assets.getJSONObject(j);
                        if (want.equals(a.optString("name"))) urls.add(a.optString("browser_download_url"));
                    }
                }
            }
        }
        if (urls.isEmpty() && PHONE_APK_URL != null && !PHONE_APK_URL.isEmpty()) {
            for (String abi : abis) {
                if (abi.startsWith("arm")) urls.add(String.format(PHONE_APK_URL, abi));
            }
        }
        if (urls.isEmpty()) throw new Exception("no phone app file for " + java.util.Arrays.toString(abis));
        return urls;
    }

    private static String fetchText(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setRequestProperty("User-Agent", "ShontiNuvio-Installer");
        try {
            int code = c.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) out.write(buffer, 0, read);
                return out.toString("UTF-8");
            }
        } finally {
            c.disconnect();
        }
    }

    /**
     * A TV or TV box: Android says leanback / television, or the UI mode is TV, or there is no touch screen at all.
     * Everything else (phones, tablets) gets the phone app.
     */
    private boolean isTvDevice() {
        PackageManager pm = getPackageManager();
        if (pm.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) return true;
        if (pm.hasSystemFeature("android.hardware.type.television")) return true;
        UiModeManager ui = (UiModeManager) getSystemService(UI_MODE_SERVICE);
        if (ui != null && ui.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION) return true;
        return !pm.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN);
    }

    private String target() {
        return phoneMode ? PHONE_PACKAGE : TV_PACKAGE;
    }

    /** Free bytes where apps are installed, or -1 when Android won't say. */
    private static long freeBytes() {
        try {
            return new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes();
        } catch (Exception e) {
            return -1;
        }
    }

    private static boolean looksLikeNoSpace(String detail) {
        if (detail == null) return false;
        String d = detail.toLowerCase();
        return d.contains("enospc") || d.contains("no space") || d.contains("insufficient_storage")
                || d.contains("insufficient storage") || d.contains("not enough space");
    }

    /** Set by "try anyway" on the no-space screen: the next attempt skips the free-space check once. */
    private volatile boolean skipSpaceCheck;

    /** The TV is too full to install: what is free, what is needed, and where to free it. -1 = unknown numbers. */
    private void showNoSpace(long freeMb, long needMb) {
        busy = false;
        screen = SCREEN_ERROR;
        other.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        message.setText(freeMb >= 0
                ? getString(R.string.error_no_space, freeMb, needMb)
                : getString(R.string.error_no_space_unknown));
        primary.setText(R.string.open_storage);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> openStorageSettings());
        secondary.setText(freeMb >= 0 ? R.string.try_anyway : R.string.try_again);
        secondary.setVisibility(View.VISIBLE);
        final boolean offerSkip = freeMb >= 0;
        secondary.setOnClickListener(v -> {
            skipSpaceCheck = offerSkip;
            startInstall();
        });
        primary.requestFocus();
    }

    private void openStorageSettings() {
        String[] actions = {Settings.ACTION_INTERNAL_STORAGE_SETTINGS, Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS,
                Settings.ACTION_SETTINGS};
        for (String action : actions) {
            try {
                startActivity(new Intent(action));
                return;
            } catch (Exception ignored) {
            }
        }
    }

    private void handleResult(Intent intent) {
        if (intent == null || !ACTION_INSTALL_RESULT.equals(intent.getAction())) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        switch (status) {
            case PackageInstaller.STATUS_PENDING_USER_ACTION: {
                Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
                if (confirm != null) {
                    try {
                        startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    } catch (Exception e) {
                        showError(e.getMessage());
                    }
                }
                break;
            }
            case PackageInstaller.STATUS_SUCCESS:
                showDone();
                break;
            case PackageInstaller.STATUS_FAILURE_ABORTED:
                showError(getString(R.string.error_cancelled));
                break;
            case PackageInstaller.STATUS_FAILURE_STORAGE:
                showNoSpace(-1, -1);
                break;
            case PackageInstaller.STATUS_FAILURE_BLOCKED:
                // Play Protect (or a device policy) refused the install.
                showError(getString(R.string.error_blocked));
                break;
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                // A newer ShontiNuvio is already on the TV (VERSION_DOWNGRADE), or one signed differently
                // (UPDATE_INCOMPATIBLE): only removing it first lets this one in.
                showBlockedByInstalled(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                break;
            default:
                String detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                if (!skipDexMetadata && detail != null && detail.contains("DEX_METADATA")) {
                    // Android refused the profile, not the app: once more without it.
                    skipDexMetadata = true;
                    busy = false;
                    startInstall();
                } else if (detail != null && (detail.contains("VERSION_DOWNGRADE") || detail.contains("UPDATE_INCOMPATIBLE"))) {
                    showBlockedByInstalled(detail);
                } else if (looksLikeNoSpace(detail)) {
                    showNoSpace(-1, -1);
                } else {
                    showError(detail);
                }
        }
    }

    /** The ShontiNuvio already on the TV is in the way: say so plainly and offer to remove it. */
    private void showBlockedByInstalled(String detail) {
        busy = false;
        screen = SCREEN_ERROR;
        other.setVisibility(View.GONE);
        progress.setVisibility(View.GONE);
        boolean newer = detail != null && detail.contains("VERSION_DOWNGRADE");
        message.setText(newer ? R.string.error_newer_installed : R.string.error_other_copy_installed);
        primary.setText(R.string.uninstall);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> uninstallTarget());
        secondary.setText(R.string.try_again);
        secondary.setVisibility(View.VISIBLE);
        secondary.setOnClickListener(v -> startInstall());
        primary.requestFocus();
    }

    // ---- ShontiNuvio ----

    private boolean isTargetInstalled() {
        try {
            PackageInfo info = getPackageManager().getPackageInfo(target(), 0);
            return info != null;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /**
     * True when the ShontiNuvio on the TV was opened from a file (Downloader, a browser), on Android 13+ where that
     * blocks its accessibility service. Anything else, or unknown, counts as fine, so the installer never pushes a
     * removal it cannot justify.
     */
    private boolean installedFromFile() {
        // Only the TV app has the Home button service this is about.
        if (phoneMode || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false;
        try {
            String by = getPackageManager().getInstallSourceInfo(target()).getInstallingPackageName();
            // Opened from a file = handed to the system package installer (Downloader, a browser, a file manager).
            // adb and app stores install through sessions and are not marked, so they are left alone.
            return by != null && by.endsWith(".packageinstaller");
        } catch (Exception e) {
            return false;
        }
    }

    private void uninstallTarget() {
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + target())));
        } catch (Exception e) {
            showError(e.getMessage());
        }
    }

    private void openTarget() {
        PackageManager pm = getPackageManager();
        Intent launch = phoneMode ? null : pm.getLeanbackLaunchIntentForPackage(target());
        if (launch == null) launch = pm.getLaunchIntentForPackage(target());
        if (launch != null) {
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
        }
    }

    // ---- layout (code only, so the installer needs no support libraries) ----

    private View buildLayout() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.rgb(18, 16, 20));

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        // Sized for a TV; on a phone screen (narrower than ~600dp) the padding and buttons shrink to fit.
        int screenWidth = getResources().getDisplayMetrics().widthPixels;
        int pad = screenWidth < dp(600) ? dp(16) : dp(48);
        int buttonWidth = Math.min(dp(420), screenWidth - 2 * pad);
        column.setPadding(pad, dp(36), pad, dp(36));

        ImageView banner = new ImageView(this);
        banner.setImageResource(R.drawable.banner);
        banner.setAdjustViewBounds(true);
        column.addView(banner, new LinearLayout.LayoutParams(dp(240), LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText(R.string.title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 34);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(16), 0, dp(16));
        column.addView(title);

        message = new TextView(this);
        message.setTextColor(Color.rgb(230, 230, 230));
        message.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
        message.setLineSpacing(0, 1.15f);
        message.setGravity(Gravity.START);
        message.setTextDirection(View.TEXT_DIRECTION_RTL);
        message.setMaxWidth(dp(820));
        column.addView(message, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(Math.min(dp(600), screenWidth - 2 * pad), dp(16));
        barParams.topMargin = dp(24);
        column.addView(progress, barParams);

        primary = makeButton(true);
        LinearLayout.LayoutParams primaryParams = new LinearLayout.LayoutParams(buttonWidth, dp(72));
        primaryParams.topMargin = dp(28);
        column.addView(primary, primaryParams);

        secondary = makeButton(false);
        LinearLayout.LayoutParams secondaryParams = new LinearLayout.LayoutParams(buttonWidth, dp(64));
        secondaryParams.topMargin = dp(14);
        column.addView(secondary, secondaryParams);

        other = makeButton(false);
        other.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        LinearLayout.LayoutParams otherParams = new LinearLayout.LayoutParams(buttonWidth, LinearLayout.LayoutParams.WRAP_CONTENT);
        otherParams.topMargin = dp(28);
        column.addView(other, otherParams);
        other.setOnClickListener(v -> {
            phoneMode = !phoneMode;
            showStart();
        });

        scroll.addView(column);
        return scroll;
    }

    /** A big button whose focus is easy to see from the couch: gold when focused. */
    private Button makeButton(boolean main) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, main ? 24 : 20);
        b.setFocusable(true);
        // On a TV the remote moves focus; on a touch screen focusable-in-touch-mode would eat the first tap.
        b.setFocusableInTouchMode(tvDevice);
        applyButtonLook(b, false, main);
        b.setOnFocusChangeListener((v, hasFocus) -> applyButtonLook((Button) v, hasFocus, main));
        return b;
    }

    private void applyButtonLook(Button b, boolean focused, boolean main) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(36));
        if (focused) {
            bg.setColor(Color.rgb(232, 180, 60));
            b.setTextColor(Color.BLACK);
        } else {
            bg.setColor(main ? Color.rgb(70, 60, 50) : Color.rgb(45, 42, 48));
            bg.setStroke(dp(2), Color.rgb(120, 110, 100));
            b.setTextColor(Color.WHITE);
        }
        b.setBackground(bg);
        b.setScaleX(focused ? 1.06f : 1f);
        b.setScaleY(focused ? 1.06f : 1f);
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()));
    }
}
