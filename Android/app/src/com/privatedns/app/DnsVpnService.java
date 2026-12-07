package com.privatedns.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class DnsVpnService extends VpnService implements Runnable {
    public static final String ACTION_START = "com.privatedns.app.action.START";
    public static final String ACTION_STATE = "com.privatedns.app.action.STATE";
    public static final String ACTION_STOP = "com.privatedns.app.action.STOP";
    public static final String EXTRA_ACTIVE = "active";

    private static final String CHANNEL_ID = "private-dns";
    private static final String DNS_ADDRESS = "10.111.222.2";
    private static final int NOTIFICATION_ID = 41;
    private static final String[] INTERCEPTED_DNS = {"8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "9.9.9.9", "149.112.112.112", "45.90.28.38", "45.90.30.38"};
    private static final String[] BUILT_IN_SERVERS = {"45.90.28.38", "45.90.30.38"};

    public static volatile boolean active = false;
    public static volatile boolean encrypted = true;
    public static volatile String[] serversUsed = BUILT_IN_SERVERS;

    private FileInputStream input;
    private FileOutputStream output;
    private ExecutorService pool;
    private Thread reader;
    private volatile boolean running;
    private ParcelFileDescriptor tunnel;
    private final Object writeLock = new Object();

    @Override
    public void onCreate() {
        super.onCreate();
        NotificationManager manager;
        if (Build.VERSION.SDK_INT >= 26 && (manager = (NotificationManager) getSystemService(NotificationManager.class)) != null) {
            NotificationChannel channel = new NotificationChannel(CHANNEL_ID, "Private DNS", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("Shown while Private DNS is on");
            channel.setShowBadge(false);
            manager.createNotificationChannel(channel);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startTunnel();
        return START_NOT_STICKY;
    }

    private Notification buildNotification() {
        PendingIntent activity = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setContentTitle("Private DNS is on")
                .setContentText("Ads and trackers are blocked")
                .setSmallIcon(R.drawable.ic_stat)
                .setContentIntent(activity)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }

    private void startTunnel() {
        if (this.running) {
            return;
        }
        startForeground(NOTIFICATION_ID, buildNotification());

        String[] custom = Settings.getServers(this);
        String[] servers = custom.length > 0 ? custom : BUILT_IN_SERVERS;
        boolean throughDoh = custom.length == 0;

        VpnService.Builder builder = new Builder();
        builder.setSession("Private DNS");
        builder.setMtu(1500);
        builder.setBlocking(true);
        builder.addAddress("10.111.222.1", 32);
        builder.addDnsServer(DNS_ADDRESS);
        builder.addRoute(DNS_ADDRESS, 32);
        for (String server : INTERCEPTED_DNS) {
            builder.addRoute(server, 32);
        }
        if (custom.length > 0) {
            for (String server : custom) {
                try {
                    builder.addRoute(server, 32);
                } catch (Exception ignored) {
                }
            }
        }
        try {
            builder.addDisallowedApplication(getPackageName());
        } catch (Exception ignored) {
        }
        builder.setConfigureIntent(PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE));
        try {
            this.tunnel = builder.establish();
        } catch (Exception e) {
            this.tunnel = null;
        }
        if (this.tunnel == null) {
            active = false;
            broadcastState();
            stopSelf();
            return;
        }

        this.input = new FileInputStream(this.tunnel.getFileDescriptor());
        this.output = new FileOutputStream(this.tunnel.getFileDescriptor());
        this.pool = Executors.newFixedThreadPool(4);
        this.running = true;
        active = true;
        encrypted = throughDoh;
        serversUsed = servers;
        Thread thread = new Thread(this, "private-dns-reader");
        this.reader = thread;
        thread.start();
        broadcastState();
    }

    @Override
    public void run() {
        byte[] buffer = new byte[32767];
        while (this.running) {
            try {
                int length = this.input.read(buffer);
                if (length > 0) {
                    accept(buffer, length);
                }
            } catch (IOException e) {
                return;
            }
        }
    }

    private void accept(byte[] buffer, int length) {
        if (length < 28) {
            return;
        }
        int version = buffer[0];
        if ((version & 0xF0) != 0x40) {
            return;
        }
        int headerLength = (version & 0x0F) * 4;
        if (headerLength < 20 || length < headerLength + 8 || (buffer[9] & 0xFF) != 17) {
            return;
        }
        // DNS packets are not fragmented by this tunnel; reject fragments so
        // partial UDP headers and payloads cannot be mistaken for full queries.
        int fragment = ((buffer[6] & 0xFF) << 8) | (buffer[7] & 0xFF);
        if ((fragment & 0x3FFF) != 0) {
            return;
        }
        int totalLength = ((buffer[2] & 0xFF) << 8) | (buffer[3] & 0xFF);
        if (totalLength < headerLength + 8 || totalLength > length) {
            return;
        }
        length = totalLength;
        int udpLength = ((buffer[headerLength + 4] & 0xFF) << 8) | (buffer[headerLength + 5] & 0xFF);
        if (udpLength < 20 || udpLength != length - headerLength
                || ((((buffer[headerLength + 2] & 0xFF) << 8) | (buffer[headerLength + 3] & 0xFF)) != 53)) {
            return;
        }
        final int replyPort = ((buffer[headerLength] & 0xFF) << 8) | (buffer[headerLength + 1] & 0xFF);
        int payloadLength = udpLength - 8;
        if (payloadLength < 12 || payloadLength > 65535) {
            return;
        }
        final byte[] query = new byte[payloadLength];
        System.arraycopy(buffer, headerLength + 8, query, 0, payloadLength);
        final byte[] source = new byte[4];
        final byte[] destination = new byte[4];
        System.arraycopy(buffer, 12, source, 0, 4);
        System.arraycopy(buffer, 16, destination, 0, 4);
        ExecutorService executor = this.pool;
        if (executor == null) {
            return;
        }
        try {
            executor.execute(new Runnable() {
                @Override
                public void run() {
                    byte[] answer;
                    try {
                        if (encrypted) {
                            answer = DohResolver.resolve(query, 5000);
                        } else {
                            answer = PlainResolver.resolve(query, serversUsed, 5000);
                        }
                        if (answer == null) {
                            answer = DnsPacket.servfail(query);
                        }
                    } catch (Exception e) {
                        answer = DnsPacket.servfail(query);
                    }
                    byte[] reply = DnsPacket.reply(source, destination, replyPort, answer);
                    synchronized (writeLock) {
                        try {
                            output.write(reply);
                        } catch (IOException ignored) {
                        }
                    }
                }
            });
        } catch (Exception ignored) {
        }
    }

    private void broadcastState() {
        Intent intent = new Intent(ACTION_STATE);
        intent.setPackage(getPackageName());
        intent.putExtra(EXTRA_ACTIVE, active);
        sendBroadcast(intent);
    }

    @Override
    public void onRevoke() {
        stopSelf();
    }

    @Override
    public void onDestroy() {
        this.running = false;
        active = false;
        ExecutorService executor = this.pool;
        if (executor != null) {
            executor.shutdownNow();
            this.pool = null;
        }
        try {
            if (this.input != null) {
                this.input.close();
            }
        } catch (IOException ignored) {
        }
        try {
            if (this.output != null) {
                this.output.close();
            }
        } catch (IOException ignored) {
        }
        try {
            if (this.tunnel != null) {
                this.tunnel.close();
            }
        } catch (IOException ignored) {
        }
        this.input = null;
        this.output = null;
        this.tunnel = null;
        broadcastState();
        stopForeground(true);
        super.onDestroy();
    }
}
