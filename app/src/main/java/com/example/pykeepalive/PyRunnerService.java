package com.example.pykeepalive;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import org.python.util.PythonInterpreter;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

public class PyRunnerService extends Service {
    private static final String TAG = "PyKeepAlive";
    private static final String CHANNEL_ID = "pykeepalive";

    private Thread runner;
    private volatile boolean running;
    private PowerManager.WakeLock wakeLock;

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
        startForeground(1, buildNotification());
        PowerManager manager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (manager != null) {
            wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "pykeepalive:runner");
            wakeLock.acquire();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (runner == null || !runner.isAlive()) {
            running = true;
            runner = new Thread(new Runnable() {
                @Override
                public void run() {
                    runPython();
                }
            }, "python-runner");
            runner.start();
        }
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        running = false;
        if (runner != null) {
            runner.interrupt();
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        super.onDestroy();
    }

    private void runPython() {
        File root = getFilesDir();
        File script = new File(root, "file.py");
        File logFile = new File(root, "file.log");
        try {
            copyAsset("file.py", script);
            prepareLibrary(root);
            configurePython(root);
            writeLog(logFile, "file.py runner started");
            while (running) {
                try {
                    PythonInterpreter interpreter = new PythonInterpreter();
                    interpreter.set("LOG_PATH", logFile.getAbsolutePath());
                    interpreter.execfile(script.getAbsolutePath());
                    interpreter.cleanup();
                    writeLog(logFile, "file.py returned; restarting in 10s");
                } catch (Throwable error) {
                    writeLog(logFile, "Python error: " + error);
                }
                if (!running) {
                    break;
                }
                try {
                    Thread.sleep(10000);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } catch (Throwable error) {
            writeLog(logFile, "Fatal: " + error);
        }
    }

    private void prepareLibrary(File root) throws Exception {
        File marker = new File(new File(root, "Lib"), ".ready");
        if (marker.exists()) {
            return;
        }
        copyAssetTree("Lib", new File(root, "Lib"));
        FileOutputStream out = new FileOutputStream(marker);
        out.write("1".getBytes("UTF-8"));
        out.close();
    }

    private void copyAssetTree(String assetPath, File destination) throws Exception {
        String[] children = getAssets().list(assetPath);
        if (children == null || children.length == 0) {
            File parent = destination.getParentFile();
            if (parent != null) {
                parent.mkdirs();
            }
            copyAsset(assetPath, destination);
            return;
        }
        destination.mkdirs();
        for (String child : children) {
            copyAssetTree(assetPath + "/" + child, new File(destination, child));
        }
    }

    private void copyAsset(String assetPath, File destination) throws Exception {
        if (destination.exists()) {
            return;
        }
        InputStream in = getAssets().open(assetPath);
        OutputStream out = new FileOutputStream(destination);
        byte[] buffer = new byte[8192];
        int count;
        while ((count = in.read(buffer)) > 0) {
            out.write(buffer, 0, count);
        }
        out.close();
        in.close();
    }

    private void configurePython(File root) {
        File library = new File(root, "Lib");
        File cache = new File(root, "cache");
        cache.mkdirs();
        System.setProperty("python.home", root.getAbsolutePath());
        System.setProperty("python.path", library.getAbsolutePath());
        System.setProperty("python.cachedir", cache.getAbsolutePath());
        System.setProperty("python.console.encoding", "UTF-8");
        System.setProperty("java.awt.headless", "true");
    }

    private void writeLog(File file, String message) {
        Log.i(TAG, message);
        try {
            FileOutputStream out = new FileOutputStream(file, true);
            out.write((message + "\n").getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL_ID, "PyKeepAlive", NotificationManager.IMPORTANCE_LOW);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) {
                manager.createNotificationChannel(channel);
            }
        }
    }

    private Notification buildNotification() {
        Intent intent = new Intent(this, MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 31) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(this, 0, intent, flags);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("PyKeepAlive")
                .setContentText("file.py is running 24/7")
                .setContentIntent(pending)
                .setOngoing(true)
                .build();
    }
}
