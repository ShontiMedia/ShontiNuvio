package com.shontinuvio.installer;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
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

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * ShontiNuvio installer: one screen, one big button. Downloads ShontiNuvio and streams it straight into a
 * PackageInstaller session (no copy on the TV's storage), the way an app store installs apps. Android 13+ then does
 * not mark ShontiNuvio as "installed from a file", so its accessibility service (the launcher's Home button) can be
 * turned on from the TV's settings.
 */
public class InstallerActivity extends Activity {

    static final String TARGET_PACKAGE = "com.shontinuvio.app";

    /**
     * What this installer installs, from its flavor (installer/build.gradle.kts): the public build (the same file the
     * Downloader code opens), or for the test installer the latest test build. The first that answers is used.
     */
    private static final String[] APK_URLS = BuildConfig.APK_URLS;

    private static final String ACTION_INSTALL_RESULT = "com.shontinuvio.installer.INSTALL_RESULT";

    private TextView message;
    private ProgressBar progress;
    private Button primary;
    private Button secondary;
    private static final int SCREEN_START = 0, SCREEN_PERMISSION = 1, SCREEN_WORKING = 2, SCREEN_DONE = 3, SCREEN_ERROR = 4;
    private volatile boolean busy;
    private int screen = SCREEN_START;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
        message.setText(installed ? R.string.intro_installed_ours : R.string.intro);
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
        progress.setVisibility(View.GONE);
        message.setText(R.string.done);
        primary.setText(R.string.open_app);
        primary.setVisibility(View.VISIBLE);
        primary.setOnClickListener(v -> openTarget());
        secondary.setVisibility(View.GONE);
        primary.requestFocus();
    }

    private void showError(String detail) {
        busy = false;
        screen = SCREEN_ERROR;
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
            showProgress(getString(R.string.downloading, 0), 0);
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
        showProgress(getString(R.string.downloading, 0), 0);
        new Thread(this::downloadAndInstall, "shonti-install").start();
    }

    private void downloadAndInstall() {
        PackageInstaller installer = getPackageManager().getPackageInstaller();
        int sessionId = -1;
        try {
            HttpURLConnection connection = open();
            long total = connection.getContentLengthLong();

            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(TARGET_PACKAGE);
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
                                    getString(known ? R.string.downloading : R.string.downloading_unknown, shown),
                                    known ? shown : -1));
                        }
                    }
                    session.fsync(out);
                } finally {
                    connection.disconnect();
                }

                runOnUiThread(() -> showProgress(getString(R.string.installing), -1));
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
            final String detail = e.getClass().getSimpleName() + (e.getMessage() != null ? ": " + e.getMessage() : "");
            runOnUiThread(() -> showError(detail));
        }
    }

    private HttpURLConnection open() throws Exception {
        Exception last = null;
        for (String url : APK_URLS) {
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
            case PackageInstaller.STATUS_FAILURE_CONFLICT:
            case PackageInstaller.STATUS_FAILURE_INCOMPATIBLE:
                // A newer ShontiNuvio is already on the TV (VERSION_DOWNGRADE), or one signed differently
                // (UPDATE_INCOMPATIBLE): only removing it first lets this one in.
                showBlockedByInstalled(intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
                break;
            default:
                String detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                if (detail != null && (detail.contains("VERSION_DOWNGRADE") || detail.contains("UPDATE_INCOMPATIBLE"))) {
                    showBlockedByInstalled(detail);
                } else {
                    showError(detail);
                }
        }
    }

    /** The ShontiNuvio already on the TV is in the way: say so plainly and offer to remove it. */
    private void showBlockedByInstalled(String detail) {
        busy = false;
        screen = SCREEN_ERROR;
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
            PackageInfo info = getPackageManager().getPackageInfo(TARGET_PACKAGE, 0);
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
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false;
        try {
            String by = getPackageManager().getInstallSourceInfo(TARGET_PACKAGE).getInstallingPackageName();
            // Opened from a file = handed to the system package installer (Downloader, a browser, a file manager).
            // adb and app stores install through sessions and are not marked, so they are left alone.
            return by != null && by.endsWith(".packageinstaller");
        } catch (Exception e) {
            return false;
        }
    }

    private void uninstallTarget() {
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + TARGET_PACKAGE)));
        } catch (Exception e) {
            showError(e.getMessage());
        }
    }

    private void openTarget() {
        PackageManager pm = getPackageManager();
        Intent launch = pm.getLeanbackLaunchIntentForPackage(TARGET_PACKAGE);
        if (launch == null) launch = pm.getLaunchIntentForPackage(TARGET_PACKAGE);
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
        int pad = dp(48);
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
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(dp(600), dp(16));
        barParams.topMargin = dp(24);
        column.addView(progress, barParams);

        primary = makeButton(true);
        LinearLayout.LayoutParams primaryParams = new LinearLayout.LayoutParams(dp(420), dp(72));
        primaryParams.topMargin = dp(28);
        column.addView(primary, primaryParams);

        secondary = makeButton(false);
        LinearLayout.LayoutParams secondaryParams = new LinearLayout.LayoutParams(dp(420), dp(64));
        secondaryParams.topMargin = dp(14);
        column.addView(secondary, secondaryParams);

        scroll.addView(column);
        return scroll;
    }

    /** A big button whose focus is easy to see from the couch: gold when focused. */
    private Button makeButton(boolean main) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, main ? 24 : 20);
        b.setFocusable(true);
        b.setFocusableInTouchMode(true);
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
