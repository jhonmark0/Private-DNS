package com.privatedns.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.app.PendingIntent;
import android.content.pm.PackageInstaller;
import android.text.InputType;
import android.text.method.DigitsKeyListener;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final String UPDATE_LOG_TAG = "PrivateDNS.Update";
    private static final int BG = 0xFFF5F5F7;
    private static final int CARD = 0xFFFFFFFF;
    private static final int TEXT = 0xFF1D1D1F;
    private static final int SECONDARY = 0xFF6E6E73;
    private static final int TERTIARY = 0xFF8E8E93;
    private static final int GREEN = 0xFF34C759;
    private static final int GREEN_TEXT = 0xFF1E8E3E;
    private static final int LINE = 0xFFF0F0F3;
    private static final int CHIP_BG = 0xFFF0F0F2;
    private static final int CHIP_TEXT = 0xFF48484A;
    private static final int DOT_OFF = 0xFFA1A1A6;
    private static final int BRAND = 0xFF3A3A3C;
    private static final int AMBER = 0xFFB25E00;
    private static final int RED = 0xFFC0362C;
    private static final int BLUE = 0xFF0071E3;
    private static final int GHOST = 0xFFE8E8ED;
    private static final int BORDER = 0xFFD6D6DB;
    private static final int HINT = 0xFFA1A1A6;
    private static final int REQ_VPN = 1;

    private boolean busy;
    private boolean registered;
    private boolean inSettings;
    private String busyTitle = "";
    private String busySub = "";
    private SwitchView toggle;
    private TextView title;
    private TextView subtitle;
    private TextView chipNetwork;
    private TextView chipCrypto;
    private TextView factNetwork;
    private TextView factDns;
    private TextView factCrypto;
    private TextView notice;
    private ScrollView mainView;
    private ScrollView settingsView;
    private EditText dnsOne;
    private EditText dnsTwo;
    private TextView settingsError;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private final Runnable hideNotice = new Runnable() {
        @Override
        public void run() {
            notice.setVisibility(View.GONE);
        }
    };

    private final BroadcastReceiver stateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent != null && DnsVpnService.ACTION_STATE.equals(intent.getAction())) {
                busy = false;
                toggle.setChecked(intent.getBooleanExtra(DnsVpnService.EXTRA_ACTIVE, false), true);
                render();
            }
        }
    };

    @Override
    protected void onCreate(Bundle bundle) {
        super.onCreate(bundle);
        Window window = getWindow();
        window.setStatusBarColor(BG);
        setContentView(buildMain());
        checkForUpdate();
        toggle.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                onToggle();
            }
        });
        render();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!registered) {
            IntentFilter filter = new IntentFilter(DnsVpnService.ACTION_STATE);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                registerReceiver(stateReceiver, filter);
            }
            registered = true;
        }
        busy = false;
        render();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (registered) {
            unregisterReceiver(stateReceiver);
            registered = false;
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public void onBackPressed() {
        if (inSettings) {
            closeSettings();
            return;
        }
        super.onBackPressed();
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }

    private int px(float value) {
        return Math.round(dp(value));
    }

    private TextView text(String value, float size, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setLineSpacing(dp(2.0f), 1.0f);
        return view;
    }

    private Typeface medium() {
        return Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    private TextView heading(String value, float size) {
        TextView view = text(value, size, TEXT);
        view.setTypeface(medium());
        view.setLetterSpacing(-0.01f);
        return view;
    }

    private LinearLayout card(int radius, int horizontal, int vertical) {
        LinearLayout view = new LinearLayout(this);
        view.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable background = new GradientDrawable();
        background.setColor(CARD);
        background.setCornerRadius(dp(radius));
        view.setBackground(background);
        view.setPadding(px(horizontal), px(vertical), px(horizontal), px(vertical));
        view.setElevation(dp(1.0f));
        return view;
    }

    private LinearLayout.LayoutParams blockParams() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
    }

    private void addBlock(LinearLayout parent, View child) {
        LinearLayout.LayoutParams params = blockParams();
        params.bottomMargin = px(12);
        parent.addView(child, params);
    }

    private ScrollView page() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        scroll.setBackgroundColor(BG);
        return scroll;
    }

    private LinearLayout pageColumn() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setPadding(px(18), px(14), px(18), px(28));
        return column;
    }

    private String appVersionLabel() {
        try {
            String versionName = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (versionName == null || versionName.trim().isEmpty()) {
                Log.e(UPDATE_LOG_TAG, "App version name is missing.");
                return "Version unavailable";
            }
            return "Version " + versionName.trim();
        } catch (PackageManager.NameNotFoundException error) {
            Log.e(UPDATE_LOG_TAG, "Could not read app version.", error);
            return "Version unavailable";
        }
    }

    private View buildMain() {
        mainView = page();
        LinearLayout column = pageColumn();
        mainView.addView(column, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        column.addView(brandRow(), blockParams());
        addBlock(column, heroCard());
        addBlock(column, factsCard());
        addBlock(column, infoCard());

        notice = text("", 11.0f, AMBER);
        notice.setGravity(Gravity.CENTER);
        notice.setVisibility(View.GONE);
        LinearLayout.LayoutParams noticeParams = blockParams();
        noticeParams.bottomMargin = px(4);
        column.addView(notice, noticeParams);

        LinearLayout gearRow = new LinearLayout(this);
        gearRow.setOrientation(LinearLayout.HORIZONTAL);
        gearRow.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        ImageView gear = new ImageView(this);
        gear.setImageResource(R.drawable.ic_gear);
        gear.setColorFilter(TERTIARY);
        gear.setContentDescription("DNS settings");
        gear.setBackgroundResource(android.R.attr.selectableItemBackgroundBorderless);
        gear.setPadding(px(4), px(4), px(4), px(4));
        gear.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                openSettings();
            }
        });
        gearRow.addView(gear, new LinearLayout.LayoutParams(px(26), px(26)));
        column.addView(gearRow);

        TextView appVersion = text(appVersionLabel(), 10.0f, TERTIARY);
        appVersion.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams versionParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
        );
        versionParams.topMargin = px(2);
        column.addView(appVersion, versionParams);

        return mainView;
    }

    private View brandRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(px(4), 0, 0, 0);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.mipmap.ic_launcher);
        row.addView(icon, new LinearLayout.LayoutParams(px(20), px(20)));
        TextView name = text("Private DNS", 13.0f, BRAND);
        name.setTypeface(medium());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.leftMargin = px(8);
        row.addView(name, params);
        return row;
    }

    private View heroCard() {
        LinearLayout card = card(26, 22, 22);

        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(top);

        TextView eyebrow = text("THIS PHONE", 10.5f, TERTIARY);
        eyebrow.setTypeface(medium());
        eyebrow.setLetterSpacing(0.08f);
        top.addView(eyebrow, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));

        toggle = new SwitchView(this);
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(px(64), px(38));
        switchParams.leftMargin = px(12);
        top.addView(toggle, switchParams);

        title = heading("Protection is off", 23.0f);
        LinearLayout.LayoutParams titleParams = blockParams();
        titleParams.topMargin = px(10);
        card.addView(title, titleParams);

        subtitle = text("Turn on to block ads and trackers on this phone.", 13.0f, SECONDARY);
        LinearLayout.LayoutParams subtitleParams = blockParams();
        subtitleParams.topMargin = px(6);
        card.addView(subtitle, subtitleParams);

        LinearLayout chips = new LinearLayout(this);
        chips.setOrientation(LinearLayout.HORIZONTAL);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chipsParams = blockParams();
        chipsParams.topMargin = px(14);
        card.addView(chips, chipsParams);

        chipNetwork = chip("No network");
        chips.addView(chipNetwork);
        chipCrypto = chip("Off");
        LinearLayout.LayoutParams cryptoParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cryptoParams.leftMargin = px(7);
        chips.addView(chipCrypto, cryptoParams);

        return card;
    }

    private TextView chip(String value) {
        TextView view = text(value, 11.5f, CHIP_TEXT);
        GradientDrawable background = new GradientDrawable();
        background.setColor(CHIP_BG);
        background.setCornerRadius(dp(999));
        view.setBackground(background);
        view.setPadding(px(10), px(5), px(10), px(5));
        view.setCompoundDrawablePadding(px(7));
        setChipDot(view, DOT_OFF);
        return view;
    }

    private void setChipDot(TextView view, int color) {
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(color);
        dot.setSize(px(6), px(6));
        view.setCompoundDrawables(dot, null, null, null);
    }

    private View factsCard() {
        LinearLayout card = card(22, 18, 4);
        View[] rows = {
                factRow("Network", "This phone", false),
                factRow("DNS servers", "Automatic", true),
                factRow("Encryption", "Not in use", false)
        };
        for (int i = 0; i < rows.length; i++) {
            card.addView(rows[i]);
            if (i < rows.length - 1) {
                card.addView(divider());
            }
        }
        factNetwork = (TextView) rows[0].getTag();
        factDns = (TextView) rows[1].getTag();
        factCrypto = (TextView) rows[2].getTag();
        return card;
    }

    private View factRow(String label, String value, boolean mono) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, px(13), 0, px(13));
        row.addView(text(label, 12.5f, SECONDARY), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.0f));
        TextView valueView = text(value, mono ? 11.5f : 13.0f, TEXT);
        valueView.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        valueView.setMaxLines(1);
        if (mono) {
            valueView.setTypeface(Typeface.MONOSPACE);
        } else {
            valueView.setTypeface(medium());
        }
        row.addView(valueView, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        row.setTag(valueView);
        return row;
    }

    private View divider() {
        View view = new View(this);
        view.setBackgroundColor(LINE);
        view.setLayoutParams(new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Math.max(1, px(0.7f))));
        return view;
    }

    private View infoCard() {
        LinearLayout card = card(22, 18, 18);
        card.addView(heading("How it works", 14.0f));
        TextView first = text("Only DNS lookups are sent to the private resolver, encrypted with HTTPS. Your browsing traffic never passes through this app.", 12.5f, SECONDARY);
        LinearLayout.LayoutParams firstParams = blockParams();
        firstParams.topMargin = px(6);
        card.addView(first, firstParams);
        TextView second = text("Android asks for a VPN connection the first time. That connection carries DNS only.", 12.5f, SECONDARY);
        LinearLayout.LayoutParams secondParams = blockParams();
        secondParams.topMargin = px(8);
        card.addView(second, secondParams);
        return card;
    }

    private String networkName() {
        ConnectivityManager manager = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        if (manager == null) {
            return "This phone";
        }
        Network network = manager.getActiveNetwork();
        if (network == null) {
            return "No network";
        }
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        if (capabilities == null) {
            return "This phone";
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            return "Wi-Fi";
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
            return "Mobile data";
        }
        if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) {
            return "Ethernet";
        }
        return "This phone";
    }

    private void render() {
        if (toggle == null) {
            return;
        }
        boolean active = DnsVpnService.active;
        if (!busy) {
            toggle.setChecked(active, true);
        }
        toggle.setEnabled(!busy);
        toggle.setAlpha(busy ? 0.55f : 1.0f);
        toggle.setBusy(busy);

        String network = networkName();
        if (busy) {
            title.setText(busyTitle);
            subtitle.setText(busySub);
        } else if (active) {
            title.setText("Protection is on");
            subtitle.setText("Ads and trackers are blocked on " + network + ".");
        } else {
            title.setText("Protection is off");
            subtitle.setText("Turn on to block ads and trackers on " + network + ".");
        }

        chipNetwork.setText(network);
        setChipDot(chipNetwork, DOT_OFF);

        boolean encrypted = active && DnsVpnService.encrypted;
        chipCrypto.setText(encrypted ? "Encrypted" : "Off");
        setChipDot(chipCrypto, encrypted ? GREEN : DOT_OFF);

        factNetwork.setText(network);
        String[] customServers = Settings.getServers(this);
        factDns.setText(active
                ? customServers.length > 0 ? join(customServers) : "Private"
                : "Automatic");
        factCrypto.setText(encrypted ? "Encrypted" : "Not in use");
        factCrypto.setTextColor(encrypted ? GREEN_TEXT : TEXT);
    }

    private String join(String[] values) {
        StringBuilder builder = new StringBuilder();
        for (String value : values) {
            if (value == null || value.length() == 0) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(" \u00b7 ");
            }
            builder.append(value);
        }
        return builder.length() == 0 ? "Automatic" : builder.toString();
    }

    private void setBusy(boolean value, String titleText, String subText) {
        busy = value;
        busyTitle = titleText;
        busySub = subText;
        render();
    }

    private void showNotice(String message, boolean error) {
        if (message == null || message.length() == 0) {
            notice.setVisibility(View.GONE);
            handler.removeCallbacks(hideNotice);
            return;
        }
        notice.setText(message);
        notice.setTextColor(error ? RED : AMBER);
        notice.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideNotice);
        handler.postDelayed(hideNotice, error ? 15000L : 9000L);
    }

    private boolean isNewerVersion(String latestTag, String currentVersion) {
        String latest = latestTag == null ? "" : latestTag.replaceAll("[^0-9.]", "");
        String current = currentVersion == null ? "" : currentVersion.replaceAll("[^0-9.]", "");
        String[] latestParts = latest.split("\\.");
        String[] currentParts = current.split("\\.");
        int length = Math.max(latestParts.length, currentParts.length);
        for (int i = 0; i < length; i++) {
            int latestPart = i < latestParts.length
                    ? Integer.parseInt(latestParts[i].length() == 0 ? "0" : latestParts[i])
                    : 0;
            int currentPart = i < currentParts.length
                    ? Integer.parseInt(currentParts[i].length() == 0 ? "0" : currentParts[i])
                    : 0;
            if (latestPart != currentPart) return latestPart > currentPart;
        }
        return false;
    }

    private void checkForUpdate() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL(
                            "https://api.github.com/repos/jhonmark0/Private-DNS/releases/latest"
                    ).openConnection();
                    connection.setRequestMethod("GET");
                    connection.setRequestProperty("Accept", "application/vnd.github+json");
                    connection.setConnectTimeout(15000);
                    connection.setReadTimeout(15000);
                    int responseCode = connection.getResponseCode();
                    if (responseCode != HttpURLConnection.HTTP_OK) {
                        Log.w(UPDATE_LOG_TAG, "Update check returned HTTP " + responseCode);
                        return;
                    }

                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(connection.getInputStream(), "UTF-8")
                    );
                    StringBuilder json = new StringBuilder();
                    String line;
                    while ((line = reader.readLine()) != null) json.append(line);
                    reader.close();

                    JSONObject release = new JSONObject(json.toString());
                    String tag = release.optString("tag_name", "");
                    String currentVersion = getPackageManager()
                            .getPackageInfo(getPackageName(), 0).versionName;
                    if (!isNewerVersion(tag, currentVersion)) return;

                    JSONArray assets = release.optJSONArray("assets");
                    if (assets == null) return;
                    String apkUrl = null;
                    long apkSize = -1;
                    for (int i = 0; i < assets.length(); i++) {
                        JSONObject asset = assets.optJSONObject(i);
                        if (asset != null
                                && "Private-DNS-Android.apk".equals(asset.optString("name"))) {
                            apkUrl = asset.optString("browser_download_url");
                            apkSize = asset.optLong("size", -1);
                            break;
                        }
                    }
                    if (apkUrl == null || apkUrl.length() == 0) {
                        Log.w(UPDATE_LOG_TAG, "Latest release has no Android APK asset");
                        return;
                    }

                    final String updateUrl = apkUrl;
                    final long updateSize = apkSize;
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Update available")
                                    .setMessage("Private DNS " + tag + " is available. Download and install it now?")
                                    .setPositiveButton("Update", new DialogInterface.OnClickListener() {
                                        @Override
                                        public void onClick(DialogInterface dialog, int which) {
                                            LinearLayout progressContent = new LinearLayout(MainActivity.this);
                                            progressContent.setOrientation(LinearLayout.VERTICAL);
                                            progressContent.setPadding(px(24), px(12), px(24), px(8));
                                            progressContent.addView(
                                                    text("Downloading Private DNS " + tag, 13.0f, SECONDARY),
                                                    new LinearLayout.LayoutParams(
                                                            LinearLayout.LayoutParams.MATCH_PARENT,
                                                            LinearLayout.LayoutParams.WRAP_CONTENT
                                                    )
                                            );

                                            ProgressBar progressBar = new ProgressBar(
                                                    MainActivity.this,
                                                    null,
                                                    android.R.attr.progressBarStyleHorizontal
                                            );
                                            progressBar.setMax(100);
                                            progressBar.setProgress(0);
                                            LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(
                                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                            );
                                            barParams.topMargin = px(14);
                                            progressContent.addView(progressBar, barParams);

                                            TextView progressPercent = text("0%", 12.0f, SECONDARY);
                                            progressPercent.setGravity(Gravity.RIGHT);
                                            LinearLayout.LayoutParams percentParams = new LinearLayout.LayoutParams(
                                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                            );
                                            percentParams.topMargin = px(6);
                                            progressContent.addView(progressPercent, percentParams);

                                            AlertDialog progressDialog = new AlertDialog.Builder(MainActivity.this)
                                                    .setTitle("Downloading update")
                                                    .setView(progressContent)
                                                    .setCancelable(false)
                                                    .create();
                                            progressDialog.show();
                                            downloadAndInstallUpdate(
                                                    updateUrl,
                                                    updateSize,
                                                    progressDialog,
                                                    progressBar,
                                                    progressPercent
                                            );
                                        }
                                    })
                                    .setNegativeButton("Later", null)
                                    .setCancelable(true)
                                    .show();
                        }
                    });
                } catch (Exception error) {
                    Log.w(UPDATE_LOG_TAG, "Could not check for updates", error);
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
        }, "private-dns-update-check").start();
    }

    private void downloadAndInstallUpdate(
            String apkUrl,
            long expectedSize,
            AlertDialog progressDialog,
            ProgressBar progressBar,
            TextView progressLabel
    ) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection connection = null;
                File apk = new File(getCacheDir(), "Private-DNS-Android-update.apk");
                int sessionId = -1;
                try {
                    connection = (HttpURLConnection) new URL(apkUrl).openConnection();
                    connection.setInstanceFollowRedirects(true);
                    connection.setConnectTimeout(30000);
                    connection.setReadTimeout(30000);
                    int responseCode = connection.getResponseCode();
                    if (responseCode != HttpURLConnection.HTTP_OK) {
                        throw new IOException("APK download returned HTTP " + responseCode);
                    }

                    long responseSize = connection.getContentLengthLong();
                    final long totalBytes = responseSize > 0 ? responseSize : expectedSize;
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!progressDialog.isShowing()) return;
                            progressBar.setIndeterminate(totalBytes <= 0);
                            if (totalBytes <= 0) progressLabel.setText("Downloading…");
                        }
                    });

                    long downloadedBytes = 0;
                    int lastPercent = -1;
                    try (InputStream input = connection.getInputStream();
                         FileOutputStream output = new FileOutputStream(apk)) {
                        byte[] buffer = new byte[8192];
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            output.write(buffer, 0, read);
                            downloadedBytes += read;
                            if (totalBytes > 0) {
                                int percent = (int) Math.min(100L, downloadedBytes * 100L / totalBytes);
                                if (percent != lastPercent) {
                                    lastPercent = percent;
                                    final int currentPercent = percent;
                                    handler.post(new Runnable() {
                                        @Override
                                        public void run() {
                                            if (progressDialog.isShowing()) {
                                                progressBar.setProgress(currentPercent);
                                                progressLabel.setText(currentPercent + "%");
                                            }
                                        }
                                    });
                                }
                            }
                        }
                    }
                    if (totalBytes > 0 && downloadedBytes != totalBytes) {
                        throw new IOException("APK download size did not match the release metadata");
                    }

                    PackageInstaller installer = getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams params =
                            new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    params.setAppPackageName(getPackageName());
                    params.setSize(apk.length());
                    sessionId = installer.createSession(params);
                    try (PackageInstaller.Session session = installer.openSession(sessionId)) {
                        try (OutputStream sessionOutput = session.openWrite("Private-DNS-update", 0, apk.length());
                             InputStream apkInput = new java.io.FileInputStream(apk)) {
                            byte[] buffer = new byte[8192];
                            int read;
                            while ((read = apkInput.read(buffer)) != -1) sessionOutput.write(buffer, 0, read);
                            session.fsync(sessionOutput);
                        }

                        Intent intent = new Intent(MainActivity.this, UpdateInstallReceiver.class);
                        intent.setAction(UpdateInstallReceiver.ACTION_INSTALL_STATUS);
                        PendingIntent pending = PendingIntent.getBroadcast(
                                MainActivity.this,
                                sessionId,
                                intent,
                                PendingIntent.FLAG_UPDATE_CURRENT
                                        | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0)
                        );
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (progressDialog.isShowing()) progressDialog.dismiss();
                            }
                        });
                        session.commit(pending.getIntentSender());
                        sessionId = -1;
                    }
                } catch (Exception error) {
                    Log.e(UPDATE_LOG_TAG, "Could not download or install update", error);
                    if (sessionId != -1) {
                        try {
                            getPackageManager().getPackageInstaller().abandonSession(sessionId);
                        } catch (Exception abandonError) {
                            Log.w(UPDATE_LOG_TAG, "Could not abandon failed install session", abandonError);
                        }
                    }
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            if (progressDialog.isShowing()) progressDialog.dismiss();
                            showNotice("Update download failed. Please download it from the website.", true);
                        }
                    });
                } finally {
                    if (connection != null) connection.disconnect();
                    if (apk.exists() && !apk.delete()) {
                        Log.w(UPDATE_LOG_TAG, "Could not delete downloaded APK from cache");
                    }
                }
            }
        }, "private-dns-update-download").start();
    }

    private void openSettings() {
        if (busy) {
            return;
        }
        if (settingsView == null) {
            settingsView = buildSettings();
        }
        String[] servers = Settings.getServers(this);
        dnsOne.setText(servers.length > 0 ? servers[0] : "");
        dnsTwo.setText(servers.length > 1 ? servers[1] : "");
        showSettingsError(null);
        inSettings = true;
        setContentView(settingsView);
        dnsOne.requestFocus();
    }

    private void closeSettings() {
        inSettings = false;
        setContentView(mainView);
        render();
    }

    private void saveSettings() {
        String one = dnsOne.getText().toString().trim();
        String two = dnsTwo.getText().toString().trim();
        String first = one.length() > 0 ? one : null;
        String second = two.length() > 0 && !two.equals(one) ? two : null;
        String[] servers = first == null ? new String[0] : (second == null ? new String[]{first} : new String[]{first, second});

        for (String server : servers) {
            if (!isIPv4(server)) {
                showSettingsError(server + " is not a valid IPv4 address.");
                return;
            }
        }

        Settings.saveServers(this, servers);
        boolean wasActive = DnsVpnService.active;
        closeSettings();
        if (wasActive) {
            showNotice("Saved. Turn off, then on to use the new DNS.", false);
        }
    }

    private boolean isIPv4(String value) {
        String[] parts = String.valueOf(value).split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String part : parts) {
            if (!part.matches("\\d{1,3}") || Integer.parseInt(part) > 255) {
                return false;
            }
        }
        return true;
    }

    private void showSettingsError(String message) {
        if (message == null || message.length() == 0) {
            settingsError.setText("");
            settingsError.setVisibility(View.GONE);
            return;
        }
        settingsError.setText(message);
        settingsError.setVisibility(View.VISIBLE);
    }

    private ScrollView buildSettings() {
        ScrollView scroll = page();
        LinearLayout column = pageColumn();
        scroll.addView(column, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout card = card(22, 22, 22);
        column.addView(card);

        card.addView(heading("Custom DNS", 14.0f));

        TextView hint = text("Leave both fields empty to use the built-in servers.", 12.0f, SECONDARY);
        LinearLayout.LayoutParams hintParams = blockParams();
        hintParams.topMargin = px(6);
        hintParams.bottomMargin = px(12);
        card.addView(hint, hintParams);

        dnsOne = field("DNS server", EditorInfo.IME_ACTION_NEXT);
        LinearLayout.LayoutParams oneParams = blockParams();
        oneParams.bottomMargin = px(8);
        card.addView(dnsOne, oneParams);

        dnsTwo = field("Backup server (optional)", EditorInfo.IME_ACTION_DONE);
        LinearLayout.LayoutParams twoParams = blockParams();
        twoParams.bottomMargin = px(8);
        card.addView(dnsTwo, twoParams);

        settingsError = text("", 11.0f, RED);
        settingsError.setVisibility(View.GONE);
        card.addView(settingsError, blockParams());

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = blockParams();
        actionsParams.topMargin = px(14);
        card.addView(actions, actionsParams);

        TextView cancel = button("Cancel", false);
        cancel.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                closeSettings();
            }
        });
        actions.addView(cancel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(30)));

        TextView save = button("Save", true);
        LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, px(30));
        saveParams.leftMargin = px(8);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View view) {
                saveSettings();
            }
        });
        actions.addView(save, saveParams);

        return scroll;
    }

    private EditText field(String hint, int action) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setHintTextColor(HINT);
        field.setTextColor(TEXT);
        field.setTextSize(12.5f);
        field.setSingleLine(true);
        field.setImeOptions(action);
        field.setInputType(InputType.TYPE_CLASS_TEXT);
        field.setKeyListener(DigitsKeyListener.getInstance("0123456789."));
        field.setPadding(px(10), 0, px(10), 0);
        field.setBackground(fieldBackground(false));
        field.setOnFocusChangeListener(new View.OnFocusChangeListener() {
            @Override
            public void onFocusChange(View view, boolean focused) {
                view.setBackground(fieldBackground(focused));
            }
        });
        return field;
    }

    private GradientDrawable fieldBackground(boolean focused) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(CARD);
        background.setCornerRadius(dp(9));
        background.setStroke(Math.max(1, px(1)), focused ? BLUE : BORDER);
        return background;
    }

    private TextView button(String label, boolean primary) {
        TextView button = new TextView(this);
        button.setText(label);
        button.setTextSize(12.0f);
        button.setTypeface(medium());
        button.setGravity(Gravity.CENTER);
        button.setTextColor(primary ? CARD : TEXT);
        button.setPadding(px(14), 0, px(14), 0);
        GradientDrawable background = new GradientDrawable();
        background.setColor(primary ? BLUE : GHOST);
        background.setCornerRadius(dp(9));
        button.setBackground(background);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private void onToggle() {
        if (busy) {
            return;
        }
        if (DnsVpnService.active) {
            stopVpn();
            return;
        }
        Intent prepare = VpnService.prepare(this);
        if (prepare != null) {
            setBusy(true, "Connecting\u2026", "Approve the VPN request from Android.");
            try {
                startActivityForResult(prepare, REQ_VPN);
                return;
            } catch (Exception e) {
                setBusy(false, "", "");
                toast("Android could not open the VPN dialog.");
                return;
            }
        }
        startVpn();
    }

    private void startVpn() {
        setBusy(true, "Connecting\u2026", "Applying the encrypted DNS settings.");
        toggle.setChecked(false, true);
        render();
        Intent intent = new Intent(this, DnsVpnService.class).setAction(DnsVpnService.ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                startForegroundService(intent);
            } else {
                startService(intent);
            }
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (busy && !DnsVpnService.active) {
                        setBusy(false, "", "");
                        toggle.setChecked(false, true);
                        render();
                        toast("Android did not start the VPN. Try again.");
                    }
                }
            }, 5000L);
        } catch (Exception e) {
            setBusy(false, "", "");
            toast("Could not start Private DNS.");
        }
    }

    private void stopVpn() {
        setBusy(true, "Turning off\u2026", "Restoring the previous DNS settings.");
        stopService(new Intent(this, DnsVpnService.class));
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (busy) {
                    setBusy(false, "", "");
                    toggle.setChecked(DnsVpnService.active, true);
                    render();
                }
            }
        }, 1500L);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_VPN) {
            return;
        }
        if (resultCode == RESULT_OK) {
            startVpn();
            return;
        }
        setBusy(false, "", "");
        toggle.setChecked(false, true);
        render();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }
}
